// Standalone streaming adapter. Intended for a serial inference worker.
use anyhow::{ensure, Context, Result};
use serde::Serialize;
use std::collections::VecDeque;
use typhoon_asr::{Model, StreamSession};

pub const FRAME_SAMPLES: usize = 320;
pub const SAMPLE_RATE: u64 = 16_000;
pub const MAX_UTTERANCE_SAMPLES: u64 = 10 * SAMPLE_RATE;
const PRE_ROLL_WINDOWS: usize = 12;
const END_QUIET_SAMPLES: u64 = 32 * FRAME_SAMPLES as u64;

#[link(name = "thaibridge_stream_vad", kind = "static")]
extern "C" {
    fn tb_vad_is_voice(pcm: *const i16, count: i32, quiet_speech: i32) -> i32;
}

#[derive(Clone, Copy)]
pub enum Sensitivity {
    Balanced,
    QuietSpeech,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum EndReason {
    Silence,
    DurationLimit,
    Explicit,
}

#[derive(Debug, Serialize)]
pub struct TokenAnchor {
    pub token: usize,
    pub sample: u64,
}

/// Positions are half-open capture samples at 16 kHz. Partials replace the
/// snapshot for the same ID; a final consumes it. Token anchors are approximate
/// encoder positions within the audio span, rather than word boundaries.
#[derive(Debug, Serialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum Event {
    Started {
        id: u64,
        start_sample: u64,
        onset_sample: u64,
    },
    Partial {
        id: u64,
        start_sample: u64,
        end_sample: u64,
        text: String,
    },
    Final {
        id: u64,
        start_sample: u64,
        end_sample: u64,
        reason: EndReason,
        text: String,
        anchors: Vec<TokenAnchor>,
    },
    Cancelled {
        id: u64,
    },
}

struct BufferedFrame {
    start: u64,
    pcm: [i16; FRAME_SAMPLES],
}

struct Utterance<'model> {
    id: u64,
    start: u64,
    end: u64,
    quiet_samples: u64,
    last_partial: String,
    stream: StreamSession<'model>,
}

impl Utterance<'_> {
    fn feed(&mut self, start: u64, pcm: &[i16]) -> bool {
        let mut normalized = [0.0f32; FRAME_SAMPLES];
        for (out, &sample) in normalized.iter_mut().zip(pcm) {
            *out = f32::from(sample) / 32768.0;
        }
        self.end = start + pcm.len() as u64;
        !self.stream.push(&normalized[..pcm.len()]).is_empty()
    }

    fn partial(&mut self) -> Option<Event> {
        let text = self.stream.text();
        if text.is_empty() || text == self.last_partial {
            return None;
        }
        self.last_partial.clone_from(&text);
        Some(Event::Partial {
            id: self.id,
            start_sample: self.start,
            end_sample: self.end,
            text,
        })
    }
}

pub struct StreamingAdapter<'model> {
    model: &'model Model,
    sensitivity: Sensitivity,
    frame_stride: u64,
    next_sample: Option<u64>,
    next_id: u64,
    pre_roll: VecDeque<BufferedFrame>,
    active: Option<Utterance<'model>>,
}

impl<'model> StreamingAdapter<'model> {
    pub fn new(model: &'model Model, sensitivity: Sensitivity) -> Result<Self> {
        let config = model
            .stream_cfg()
            .context("a causal streaming model is required")?;
        ensure!(
            model.global_norm().is_some(),
            "missing streaming normalization statistics"
        );
        ensure!(
            model.cfg.sample_rate as u64 == SAMPLE_RATE && matches!(config.chunk_enc, 7 | 13),
            "expected a 16 kHz Edge Streaming pack in a supported attention context"
        );
        Ok(Self {
            model,
            sensitivity,
            frame_stride: (model.enc_frame_s() * SAMPLE_RATE as f32).round() as u64,
            next_sample: None,
            next_id: 1,
            pre_roll: VecDeque::with_capacity(PRE_ROLL_WINDOWS),
            active: None,
        })
    }

    /// Feed one contiguous capture frame. No inference work is queued here.
    /// A caller that drops audio must explicitly cancel or reset at the gap.
    pub fn push(&mut self, start: u64, pcm: &[i16; FRAME_SAMPLES]) -> Result<Vec<Event>> {
        self.process(start, pcm, false)
    }

    /// Complete the current utterance, optionally with the remaining partial PCM
    /// frame. Calling finish again with no audio does not publish another final.
    pub fn finish(&mut self, tail: Option<(u64, &[i16])>) -> Result<Vec<Event>> {
        if let Some((start, pcm)) = tail {
            ensure!(
                !pcm.is_empty() && pcm.len() < FRAME_SAMPLES,
                "invalid final PCM tail"
            );
            return self.process(start, pcm, true);
        }
        self.pre_roll.clear();
        Ok(self.finalize(EndReason::Explicit)?.into_iter().collect())
    }

    /// Abandon provisional text and history. The capture clock still advances.
    pub fn cancel(&mut self) -> Option<Event> {
        self.pre_roll.clear();
        self.active
            .take()
            .map(|active| Event::Cancelled { id: active.id })
    }

    /// Restart capture at a new position. IDs stay unique for this adapter.
    pub fn reset(&mut self) -> Option<Event> {
        self.next_sample = None;
        self.cancel()
    }

    fn process(&mut self, start: u64, pcm: &[i16], finish: bool) -> Result<Vec<Event>> {
        ensure!(
            self.next_sample.is_none_or(|expected| start == expected),
            "non-contiguous capture frame"
        );
        let end = start
            .checked_add(pcm.len() as u64)
            .context("capture clock overflow")?;
        // The slice outlives the call, and all callers limit it to one window.
        let voiced = unsafe {
            tb_vad_is_voice(
                pcm.as_ptr(),
                pcm.len() as i32,
                i32::from(matches!(self.sensitivity, Sensitivity::QuietSpeech)),
            ) != 0
        };

        let mut events = Vec::with_capacity(2);
        if self.active.is_none() {
            if !voiced {
                if finish {
                    self.pre_roll.clear();
                } else {
                    if self.pre_roll.len() == PRE_ROLL_WINDOWS {
                        self.pre_roll.pop_front();
                    }
                    self.pre_roll.push_back(BufferedFrame {
                        start,
                        pcm: pcm.try_into().expect("complete capture frame"),
                    });
                }
                self.next_sample = Some(end);
                return Ok(events);
            }
            let utterance_start = self.pre_roll.front().map_or(start, |frame| frame.start);
            let mut active = Utterance {
                id: self.next_id,
                start: utterance_start,
                end: utterance_start,
                quiet_samples: 0,
                last_partial: String::new(),
                stream: StreamSession::new(self.model)?,
            };
            self.next_id = self
                .next_id
                .checked_add(1)
                .context("utterance ID overflow")?;
            for frame in self.pre_roll.drain(..) {
                active.feed(frame.start, &frame.pcm);
            }
            events.push(Event::Started {
                id: active.id,
                start_sample: utterance_start,
                onset_sample: start,
            });
            self.active = Some(active);
        }

        self.next_sample = Some(end);
        let active = self.active.as_mut().expect("onset opens a stream");
        let emitted = active.feed(start, pcm);
        active.quiet_samples = if voiced {
            0
        } else {
            active.quiet_samples + pcm.len() as u64
        };
        let reason = if finish {
            Some(EndReason::Explicit)
        } else if active.quiet_samples >= END_QUIET_SAMPLES {
            Some(EndReason::Silence)
        } else if active.end - active.start >= MAX_UTTERANCE_SAMPLES {
            Some(EndReason::DurationLimit)
        } else {
            None
        };

        if let Some(reason) = reason {
            events.extend(self.finalize(reason)?);
        } else if emitted {
            events.extend(active.partial());
        }
        Ok(events)
    }

    fn finalize(&mut self, reason: EndReason) -> Result<Option<Event>> {
        let Some(mut active) = self.active.take() else {
            return Ok(None);
        };
        let captured = active.end - active.start;
        // The pinned mel frontend uses reflection padding. Supply a minimum
        // complete window for a sub-frame utterance, without extending its
        // capture span or attributing synthetic samples to the recording.
        if captured < FRAME_SAMPLES as u64 {
            let zeros = [0.0; FRAME_SAMPLES];
            active
                .stream
                .push(&zeros[..FRAME_SAMPLES - captured as usize]);
        }
        active.stream.finish();
        let result = active.stream.transcript(None)?;
        let anchors = result
            .tokens
            .into_iter()
            .zip(result.frames)
            .map(|(token, frame)| {
                let relative =
                    (frame as u64 * self.frame_stride).min(active.end - active.start - 1);
                TokenAnchor {
                    token,
                    sample: active.start + relative,
                }
            })
            .collect();
        Ok(Some(Event::Final {
            id: active.id,
            start_sample: active.start,
            end_sample: active.end,
            reason,
            text: result.text,
            anchors,
        }))
    }
}
