use super::adapter::{Event, StreamingAdapter, FRAME_SAMPLES};
use anyhow::{Context, Result};
use serde::Serialize;
use std::collections::VecDeque;
use std::sync::{Arc, Condvar, Mutex};
use std::thread::{self, JoinHandle};

const OUTPUT_LIMIT: usize = 32;
pub const INPUT_LIMIT: usize = 256;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(i32)]
pub enum Status {
    Accepted = 0,
    Backpressure = 1,
    Unavailable = 2,
    Invalid = 3,
}

#[derive(Clone, Serialize)]
pub struct Provenance {
    pub model: &'static str,
    pub source_revision: &'static str,
    pub runtime_revision: &'static str,
    pub weights_sha256: &'static str,
    pub config_sha256: &'static str,
    pub lookahead_ms: u32,
}

#[derive(Serialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum Output {
    Ready {
        provenance: Provenance,
    },
    Utterance {
        #[serde(flatten)]
        event: Event,
        #[serde(skip_serializing_if = "Option::is_none")]
        provenance: Option<Provenance>,
    },
    Gap {
        start_sample: u64,
        end_sample: u64,
        reason: &'static str,
    },
    Barrier {
        next_sample: u64,
        reset: bool,
    },
    Terminal {
        reason: &'static str,
        detail: Option<String>,
        unresolved: Option<(u64, u64)>,
    },
}

struct Frame {
    start: u64,
    pcm: [i16; FRAME_SAMPLES],
    len: usize,
}

impl Frame {
    fn new(start: u64, pcm: &[i16]) -> Self {
        let mut data = [0; FRAME_SAMPLES];
        data[..pcm.len()].copy_from_slice(pcm);
        Self {
            start,
            pcm: data,
            len: pcm.len(),
        }
    }
}

enum Command {
    Audio(Frame),
    Fence {
        discard_end: u64,
        resume: u64,
        reset: bool,
    },
    Stop {
        end: u64,
        tail: Option<Frame>,
    },
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Phase {
    Loading,
    Ready,
    Barrier,
    Draining,
    Terminal,
    Closing,
}

struct State {
    phase: Phase,
    frontier: u64,
    callback_end: u64,
    capacity: usize,
    input: VecDeque<Frame>,
    control: Option<Command>,
    output: VecDeque<Output>,
    terminal: Option<Output>,
}

type Shared = (Mutex<State>, Condvar);

pub struct Worker {
    shared: Arc<Shared>,
    thread: Option<JoinHandle<()>>,
    ingress: Mutex<Ingress>,
}

struct Ingress {
    next: u64,
    used: usize,
    pcm: [i16; FRAME_SAMPLES],
}

impl Ingress {
    fn append(&mut self, start: u64, pcm: &[i16], mut offer: impl FnMut(u64, &[i16]) -> Status) -> Status {
        let Some(end) = start.checked_add(pcm.len() as u64) else {
            return Status::Invalid;
        };
        if start < self.next || pcm.is_empty() {
            return Status::Invalid;
        }
        if start != self.next {
            // Never splice a partial frame across missing capture.
            self.used = 0;
        }
        self.next = start;
        let mut result = Status::Accepted;
        for part in pcm {
            self.pcm[self.used] = *part;
            self.used += 1;
            self.next += 1;
            if self.used == FRAME_SAMPLES {
                self.used = 0;
                match offer(self.next - FRAME_SAMPLES as u64, &self.pcm) {
                    Status::Accepted => {}
                    Status::Backpressure => result = Status::Backpressure,
                    failure => {
                        self.next = end;
                        return failure;
                    }
                }
            }
        }
        result
    }
}

pub trait Decoder {
    fn push(&mut self, start: u64, pcm: &[i16; FRAME_SAMPLES]) -> Result<Vec<Event>>;
    fn finish(&mut self, tail: Option<(u64, &[i16])>) -> Result<Vec<Event>>;
    fn reset(&mut self);
}

impl Decoder for StreamingAdapter<'_> {
    fn push(&mut self, start: u64, pcm: &[i16; FRAME_SAMPLES]) -> Result<Vec<Event>> {
        self.push(start, pcm)
    }
    fn finish(&mut self, tail: Option<(u64, &[i16])>) -> Result<Vec<Event>> {
        self.finish(tail)
    }
    fn reset(&mut self) {
        self.reset();
    }
}

impl Worker {
    pub fn spawn(
        start: u64,
        capacity: usize,
        entry: impl FnOnce(Runner) -> Result<()> + Send + 'static,
    ) -> Result<Self> {
        anyhow::ensure!(
            (1..=INPUT_LIMIT).contains(&capacity),
            "invalid queue capacity"
        );
        let shared = Arc::new((
            Mutex::new(State {
                phase: Phase::Loading,
                frontier: start,
                callback_end: start,
                capacity,
                input: VecDeque::with_capacity(capacity),
                control: None,
                output: VecDeque::with_capacity(OUTPUT_LIMIT),
                terminal: None,
            }),
            Condvar::new(),
        ));
        let state = shared.clone();
        let thread = thread::Builder::new()
            .name("ThaiBridge streaming".into())
            .spawn(move || {
                let runner = Runner {
                    shared: state.clone(),
                    expected: start,
                    visible: None,
                };
                if let Err(error) = entry(runner) {
                    let mut s = state.0.lock().unwrap();
                    if s.phase == Phase::Loading {
                        terminal(&mut s, "load_failed", Some(format!("{error:#}")), start);
                    }
                }
            })?;
        Ok(Self {
            shared,
            thread: Some(thread),
            ingress: Mutex::new(Ingress { next: start, used: 0, pcm: [0; FRAME_SAMPLES] }),
        })
    }

    // A callback producer uses ingest/finish instead of passing preassembled frames.
    pub fn ingest(&self, start: u64, pcm: &[i16]) -> Status {
        let mut ingress = self.ingress.lock().unwrap();
        {
            let mut s = self.shared.0.lock().unwrap();
            if s.phase != Phase::Ready {
                return Status::Unavailable;
            }
            let Some(end) = start.checked_add(pcm.len() as u64) else {
                return Status::Invalid;
            };
            if start < ingress.next || start < s.frontier || pcm.is_empty() {
                return Status::Invalid;
            }
            // Keep the callback's extent even if the worker terminates before
            // its last partial frame reaches the decoder.
            s.callback_end = end;
        }
        ingress.append(start, pcm, |start, pcm| self.offer(start, pcm))
    }

    pub fn finish_input(&self) -> Status {
        let ingress = self.ingress.lock().unwrap();
        self.stop(ingress.next, &ingress.pcm[..ingress.used])
    }

    pub fn offer(&self, start: u64, pcm: &[i16]) -> Status {
        if pcm.len() != FRAME_SAMPLES {
            return Status::Invalid;
        }
        let Some(end) = start.checked_add(FRAME_SAMPLES as u64) else {
            return Status::Invalid;
        };
        let mut s = self.shared.0.lock().unwrap();
        if s.phase != Phase::Ready {
            return Status::Unavailable;
        }
        if start < s.frontier {
            return Status::Invalid;
        }
        s.frontier = end;
        if s.input.len() == s.capacity {
            return Status::Backpressure;
        }
        s.input.push_back(Frame::new(start, pcm));
        self.shared.1.notify_one();
        Status::Accepted
    }

    pub fn fence(&self, reset_to: Option<u64>) -> Status {
        let mut ingress = self.ingress.lock().unwrap();
        let mut s = self.shared.0.lock().unwrap();
        if s.phase != Phase::Ready {
            return Status::Unavailable;
        }
        let discard_end = s.frontier.max(ingress.next);
        let resume = reset_to.unwrap_or(discard_end);
        ingress.next = resume;
        ingress.used = 0;
        s.input.clear();
        s.phase = Phase::Barrier;
        s.control = Some(Command::Fence {
            discard_end,
            resume,
            reset: reset_to.is_some(),
        });
        self.shared.1.notify_one();
        Status::Accepted
    }

    pub fn stop(&self, end: u64, pcm: &[i16]) -> Status {
        if pcm.len() >= FRAME_SAMPLES {
            return Status::Invalid;
        }
        let Some(start) = end.checked_sub(pcm.len() as u64) else {
            return Status::Invalid;
        };
        let mut s = self.shared.0.lock().unwrap();
        if s.phase != Phase::Ready {
            return Status::Unavailable;
        }
        if start < s.frontier {
            return Status::Invalid;
        }
        s.frontier = end;
        s.phase = Phase::Draining;
        let tail = (!pcm.is_empty()).then(|| Frame::new(start, pcm));
        s.control = Some(Command::Stop { end, tail });
        self.shared.1.notify_one();
        Status::Accepted
    }

    pub fn poll(&self) -> Option<Output> {
        let mut s = self.shared.0.lock().unwrap();
        s.output.pop_front().or_else(|| s.terminal.take())
    }
}

impl Drop for Worker {
    fn drop(&mut self) {
        {
            let mut s = self.shared.0.lock().unwrap();
            s.phase = Phase::Closing;
            s.input.clear();
            s.control = None;
            self.shared.1.notify_one();
        }
        if let Some(thread) = self.thread.take() {
            let _ = thread.join();
        }
    }
}

fn terminal(s: &mut State, reason: &'static str, detail: Option<String>, expected: u64) {
    s.input.clear();
    s.control = None;
    s.phase = Phase::Terminal;
    s.terminal = Some(Output::Terminal {
        reason,
        detail,
        unresolved: (s.frontier.max(s.callback_end) > expected)
            .then_some((expected, s.frontier.max(s.callback_end))),
    });
}

fn partial(output: &Output) -> Option<u64> {
    match output {
        Output::Utterance {
            event: Event::Partial { id, .. },
            ..
        } => Some(*id),
        _ => None,
    }
}

pub struct Runner {
    shared: Arc<Shared>,
    expected: u64,
    visible: Option<u64>,
}

impl Runner {
    fn next(&self) -> Option<Command> {
        let (lock, wake) = &*self.shared;
        let mut s = lock.lock().unwrap();
        loop {
            match s.phase {
                Phase::Closing | Phase::Terminal => return None,
                Phase::Barrier => return s.control.take(),
                _ => {}
            }
            if let Some(frame) = s.input.pop_front() {
                return Some(Command::Audio(frame));
            }
            if let Some(command) = s.control.take() {
                return Some(command);
            }
            s = wake.wait(s).unwrap();
        }
    }

    fn split(
        decoder: &mut impl Decoder,
        visible: &mut Option<u64>,
        messages: &mut Vec<Output>,
        from: u64,
        to: u64,
        reason: &'static str,
    ) {
        decoder.reset();
        if let Some(id) = visible.take() {
            messages.push(Output::Utterance {
                event: Event::Cancelled { id },
                provenance: None,
            });
        }
        if from < to {
            messages.push(Output::Gap {
                start_sample: from,
                end_sample: to,
                reason,
            });
        }
    }

    pub fn run(mut self, mut decoder: impl Decoder, provenance: Provenance) -> Result<()> {
        {
            let mut s = self.shared.0.lock().unwrap();
            if s.phase == Phase::Closing {
                return Ok(());
            }
            s.output.push_back(Output::Ready {
                provenance: provenance.clone(),
            });
            s.phase = Phase::Ready;
        }

        while let Some(command) = self.next() {
            let mut messages = Vec::new();
            let mut visible = self.visible;
            let mut expected = self.expected;
            let fence = matches!(command, Command::Fence { .. });
            let stop = matches!(command, Command::Stop { .. });
            let result = match command {
                Command::Audio(frame) => {
                    if expected != frame.start {
                        Self::split(
                            &mut decoder,
                            &mut visible,
                            &mut messages,
                            expected,
                            frame.start,
                            "missing_capture",
                        );
                    }
                    expected = frame.start + frame.len as u64;
                    decoder.push(frame.start, &frame.pcm)
                }
                Command::Fence {
                    discard_end,
                    resume,
                    reset,
                } => {
                    Self::split(
                        &mut decoder,
                        &mut visible,
                        &mut messages,
                        expected,
                        discard_end,
                        "discarded_by_control",
                    );
                    expected = resume;
                    messages.push(Output::Barrier {
                        next_sample: resume,
                        reset,
                    });
                    Ok(Vec::new())
                }
                Command::Stop { end, tail } => {
                    let start = tail.as_ref().map_or(end, |f| f.start);
                    if expected != start {
                        Self::split(
                            &mut decoder,
                            &mut visible,
                            &mut messages,
                            expected,
                            start,
                            "missing_capture",
                        );
                    }
                    expected = end;
                    decoder.finish(tail.as_ref().map(|f| (f.start, &f.pcm[..f.len])))
                }
            };

            let mut s = self.shared.0.lock().unwrap();
            if s.phase == Phase::Closing {
                return Ok(());
            }
            // Discard any completion from a decoder call that was in flight when
            // a cancellation/reset was requested. The fence uses last published progress.
            if s.phase == Phase::Barrier && !fence {
                continue;
            }
            let events = match result.context("streaming decode") {
                Ok(events) => events,
                Err(error) => {
                    terminal(
                        &mut s,
                        "decode_failed",
                        Some(format!("{error:#}")),
                        self.expected,
                    );
                    return Ok(());
                }
            };
            for event in events {
                match &event {
                    Event::Started { id, .. } => visible = Some(*id),
                    Event::Final { .. } | Event::Cancelled { .. } => visible = None,
                    Event::Partial { .. } => {}
                }
                let model = matches!(event, Event::Final { .. }).then(|| provenance.clone());
                messages.push(Output::Utterance {
                    event,
                    provenance: model,
                });
            }
            for message in &messages {
                let replace = match message {
                    Output::Utterance {
                        event:
                            Event::Partial { id, .. }
                            | Event::Final { id, .. }
                            | Event::Cancelled { id },
                        ..
                    } => Some(*id),
                    _ => None,
                };
                if let Some(id) = replace {
                    s.output.retain(|item| partial(item) != Some(id));
                }
            }
            let reliable = messages
                .iter()
                .filter(|item| partial(item).is_none())
                .count();
            while s.output.len() + reliable > OUTPUT_LIMIT {
                let Some(index) = s.output.iter().position(|item| partial(item).is_some()) else {
                    break;
                };
                s.output.remove(index);
            }
            if s.output.len() + reliable > OUTPUT_LIMIT {
                terminal(&mut s, "event_backpressure", None, self.expected);
                return Ok(());
            }
            let mut spare = OUTPUT_LIMIT - s.output.len() - reliable;
            for message in messages {
                if partial(&message).is_some() {
                    if spare == 0 {
                        continue;
                    }
                    spare -= 1;
                }
                s.output.push_back(message);
            }
            self.expected = expected;
            self.visible = visible;
            if fence {
                s.frontier = expected;
                s.callback_end = expected;
                s.phase = Phase::Ready;
            }
            if stop {
                terminal(&mut s, "stopped", None, expected);
                return Ok(());
            }
        }
        Ok(())
    }
}
