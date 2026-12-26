use super::adapter::{EndReason, Event, FRAME_SAMPLES};
use super::worker::{Decoder, Output, Provenance, Status, Worker};
use anyhow::Result;
use std::{
    sync::mpsc::{self, Receiver, SyncSender},
    thread,
    time::{Duration, Instant},
};

const PCM: [i16; FRAME_SAMPLES] = [0; FRAME_SAMPLES];

struct Gate {
    at: u64,
    entered: SyncSender<()>,
    resume: Receiver<()>,
}

#[derive(Default)]
struct Fake {
    gate: Option<Gate>,
    id: u64,
    open: Option<u64>,
    end: u64,
    finalize_each: bool,
    fail_at: Option<u64>,
}

impl Decoder for Fake {
    fn push(&mut self, start: u64, _: &[i16; FRAME_SAMPLES]) -> Result<Vec<Event>> {
        if let Some(gate) = self.gate.take_if(|g| g.at == start) {
            gate.entered.send(())?;
            gate.resume.recv_timeout(Duration::from_secs(5))?;
        }
        anyhow::ensure!(self.fail_at != Some(start), "fixture decode failure");
        let mut events = Vec::new();
        let onset = *self.open.get_or_insert_with(|| {
            self.id += 1;
            events.push(Event::Started {
                id: self.id,
                start_sample: start,
                onset_sample: start,
            });
            start
        });
        self.end = start + FRAME_SAMPLES as u64;
        if self.finalize_each {
            events.extend(self.finish(None)?);
        } else {
            events.push(Event::Partial {
                id: self.id,
                start_sample: onset,
                end_sample: self.end,
                text: self.end.to_string(),
            });
        }
        Ok(events)
    }
    fn finish(&mut self, tail: Option<(u64, &[i16])>) -> Result<Vec<Event>> {
        let mut events = Vec::new();
        if let Some((start, pcm)) = tail {
            if self.open.is_none() {
                self.open = Some(start);
                self.id += 1;
                events.push(Event::Started {
                    id: self.id,
                    start_sample: start,
                    onset_sample: start,
                });
            }
            self.end = start + pcm.len() as u64;
        }
        if let Some(start_sample) = self.open.take() {
            events.push(Event::Final {
                id: self.id,
                start_sample,
                end_sample: self.end,
                reason: EndReason::Explicit,
                text: "final".into(),
                anchors: vec![],
            });
        }
        Ok(events)
    }
    fn reset(&mut self) {
        self.open = None;
    }
}

fn provenance() -> Provenance {
    Provenance {
        model: "synthetic",
        source_revision: "fixture",
        runtime_revision: "fixture",
        weights_sha256: "fixture",
        config_sha256: "fixture",
        lookahead_ms: 960,
    }
}

fn open(fake: Fake, capacity: usize) -> Worker {
    let worker = Worker::spawn(0, capacity, move |runner| runner.run(fake, provenance())).unwrap();
    assert!(matches!(next(&worker), Output::Ready { .. }));
    worker
}

fn next(worker: &Worker) -> Output {
    let deadline = Instant::now() + Duration::from_secs(5);
    loop {
        if let Some(message) = worker.poll() {
            return message;
        }
        assert!(Instant::now() < deadline, "event deadline exceeded");
        thread::sleep(Duration::from_millis(1));
    }
}

fn gate(at: u64) -> (Gate, Receiver<()>, SyncSender<()>) {
    let (enter, entered) = mpsc::sync_channel(1);
    let (resume, wait) = mpsc::sync_channel(1);
    (
        Gate {
            at,
            entered: enter,
            resume: wait,
        },
        entered,
        resume,
    )
}

#[test]
fn callback_fragments_gap_and_stop_tail_preserve_positions() {
    let worker = open(Fake::default(), 8);
    assert_eq!(worker.ingest(0, &PCM[..117]), Status::Accepted);
    assert_eq!(worker.ingest(117, &PCM[..223]), Status::Accepted);
    assert_eq!(worker.ingest(339, &PCM[..1]), Status::Invalid);
    assert_eq!(worker.ingest(400, &PCM), Status::Accepted);
    assert_eq!(worker.ingest(720, &PCM[..17]), Status::Accepted);
    assert_eq!(worker.finish_input(), Status::Accepted);
    let mut gaps = Vec::new();
    let mut finals = Vec::new();
    loop {
        match next(&worker) {
            Output::Gap { start_sample, end_sample, reason } => gaps.push((start_sample, end_sample, reason)),
            Output::Utterance { event: Event::Final { id, start_sample, end_sample, .. }, .. } => {
                finals.push((id, start_sample, end_sample));
            }
            Output::Terminal { reason, unresolved, .. } => {
                assert_eq!(reason, "stopped");
                assert!(unresolved.is_none());
                break;
            }
            _ => {}
        }
    }
    assert_eq!(gaps, [(320, 400, "missing_capture")]);
    assert_eq!(finals, [(2, 400, 737)]);
}

#[test]
fn callback_cancel_accounts_for_staged_tail() {
    let worker = open(Fake::default(), 8);
    assert_eq!(worker.ingest(0, &PCM[..17]), Status::Accepted);
    assert_eq!(worker.fence(None), Status::Accepted);
    assert!(matches!(next(&worker), Output::Gap {
        start_sample: 0, end_sample: 17, reason: "discarded_by_control"
    }));
    assert!(matches!(next(&worker), Output::Barrier { next_sample: 17, reset: false }));
    assert_eq!(worker.ingest(17, &PCM[..19]), Status::Accepted);
    assert_eq!(worker.finish_input(), Status::Accepted);
}

#[test]
fn callback_decode_failure_reports_extent_including_unsubmitted_tail() {
    let worker = open(Fake { fail_at: Some(0), ..Fake::default() }, 8);
    assert_eq!(worker.ingest(0, &[0; FRAME_SAMPLES + 17]), Status::Accepted);
    assert!(matches!(next(&worker), Output::Terminal {
        reason: "decode_failed", unresolved: Some((0, 337)), ..
    }));
}

/// Collects gaps, cancelled IDs and finals through a terminal `stopped` event.
fn drain_stopped(worker: &Worker) -> (Vec<(u64, u64, &'static str)>, Vec<u64>, Vec<(u64, u64, u64)>) {
    let (mut gaps, mut cancelled, mut finals) = (Vec::new(), Vec::new(), Vec::new());
    loop {
        match next(worker) {
            Output::Gap { start_sample, end_sample, reason } => gaps.push((start_sample, end_sample, reason)),
            Output::Utterance { event: Event::Cancelled { id }, .. } => cancelled.push(id),
            Output::Utterance { event: Event::Final { id, start_sample, end_sample, .. }, provenance } => {
                assert!(provenance.is_some(), "final without model provenance");
                finals.push((id, start_sample, end_sample));
            }
            Output::Terminal { reason, unresolved, .. } => {
                assert_eq!(reason, "stopped");
                assert!(unresolved.is_none());
                return (gaps, cancelled, finals);
            }
            Output::Ready { .. } => panic!("duplicate ready"),
            _ => {}
        }
    }
}

#[test]
fn callback_input_waits_for_model_readiness() {
    let (go, wait) = mpsc::sync_channel::<()>(1);
    let worker = Worker::spawn(0, 4, move |runner| {
        wait.recv_timeout(Duration::from_secs(5))?;
        runner.run(Fake::default(), provenance())
    })
    .unwrap();
    assert_eq!(worker.ingest(0, &PCM[..17]), Status::Unavailable);
    assert_eq!(worker.finish_input(), Status::Unavailable);
    assert_eq!(worker.fence(None), Status::Unavailable);
    assert!(worker.poll().is_none());
    go.send(()).unwrap();
    assert!(matches!(next(&worker), Output::Ready { provenance: Provenance { lookahead_ms: 960, .. } }));
    // Rejected pre-ready input never advanced the callback clock.
    assert_eq!(worker.ingest(0, &PCM[..17]), Status::Accepted);
    assert_eq!(worker.ingest(17, &[]), Status::Invalid);
    assert_eq!(worker.finish_input(), Status::Accepted);
    let (gaps, cancelled, finals) = drain_stopped(&worker);
    assert!(gaps.is_empty() && cancelled.is_empty());
    assert_eq!(finals, [(1, 0, 17)]);
}

#[test]
fn load_failure_is_terminal_before_capture() {
    let worker = Worker::spawn(0, 4, |_| anyhow::bail!("fixture pack rejected")).unwrap();
    match next(&worker) {
        Output::Terminal { reason, detail, unresolved } => {
            assert_eq!(reason, "load_failed");
            assert!(detail.unwrap().contains("fixture pack rejected"));
            assert!(unresolved.is_none());
        }
        _ => panic!("expected load failure"),
    }
    assert_eq!(worker.ingest(0, &PCM[..1]), Status::Unavailable);
    assert_eq!(worker.finish_input(), Status::Unavailable);
    assert!(worker.poll().is_none());
}

#[test]
fn callback_backpressure_reports_dropped_frames_before_stop_tail() {
    let (gate, entered, resume) = gate(0);
    let worker = open(Fake { gate: Some(gate), ..Fake::default() }, 1);
    assert_eq!(worker.ingest(0, &PCM), Status::Accepted);
    entered.recv_timeout(Duration::from_secs(5)).unwrap();
    // One callback: frame 320 queues, 640 and 960 overflow, 17 samples stay staged.
    assert_eq!(worker.ingest(320, &[0; 3 * FRAME_SAMPLES + 17]), Status::Backpressure);
    assert_eq!(worker.finish_input(), Status::Accepted);
    resume.send(()).unwrap();
    let (gaps, cancelled, finals) = drain_stopped(&worker);
    assert_eq!(gaps, [(640, 1280, "missing_capture")]);
    assert_eq!(cancelled, [1]);
    assert_eq!(finals, [(2, 1280, 1297)]);
}

#[test]
fn callback_audio_rejected_during_barrier_becomes_a_gap() {
    let (gate, entered, resume) = gate(0);
    let worker = open(Fake { gate: Some(gate), ..Fake::default() }, 8);
    assert_eq!(worker.ingest(0, &[0; FRAME_SAMPLES + 5]), Status::Accepted);
    entered.recv_timeout(Duration::from_secs(5)).unwrap();
    assert_eq!(worker.fence(None), Status::Accepted);
    assert_eq!(worker.ingest(325, &PCM[..10]), Status::Unavailable);
    assert_eq!(worker.finish_input(), Status::Unavailable);
    resume.send(()).unwrap();
    // The in-flight decode is discarded, so no Started for it is published.
    assert!(matches!(next(&worker), Output::Gap { start_sample: 0, end_sample: 325, reason: "discarded_by_control" }));
    assert!(matches!(next(&worker), Output::Barrier { next_sample: 325, reset: false }));
    assert_eq!(worker.ingest(400, &[0; FRAME_SAMPLES + 10]), Status::Accepted);
    assert_eq!(worker.finish_input(), Status::Accepted);
    let (gaps, cancelled, finals) = drain_stopped(&worker);
    assert_eq!(gaps, [(325, 400, "missing_capture")]);
    assert!(cancelled.is_empty());
    assert_eq!(finals, [(2, 400, 730)]);
}

#[test]
fn buffered_queue_absorbs_mobile_chunk_latency_without_gaps() {
    let (gate, entered, resume) = gate(0);
    // 192 frames = 3.84 s; simulate 1.2 s (60 frames) arriving during a slow mobile decode call.
    let worker = open(Fake { gate: Some(gate), ..Fake::default() }, 192);
    assert_eq!(worker.ingest(0, &PCM), Status::Accepted);
    entered.recv_timeout(Duration::from_secs(5)).unwrap();
    for i in 1..60u64 {
        assert_eq!(worker.ingest(i * FRAME_SAMPLES as u64, &PCM), Status::Accepted);
    }
    assert_eq!(worker.finish_input(), Status::Accepted);
    resume.send(()).unwrap();
    let (gaps, cancelled, finals) = drain_stopped(&worker);
    assert!(gaps.is_empty(), "unexpected gap: {gaps:?}");
    assert!(cancelled.is_empty());
    assert_eq!(finals, [(1, 0, 60 * FRAME_SAMPLES as u64)]);
}

#[test]
fn reports_overflow_and_trailing_drop_before_stop_tail() {
    let (gate, entered, resume) = gate(0);
    let w = open(
        Fake {
            gate: Some(gate),
            ..Fake::default()
        },
        1,
    );
    assert_eq!(w.offer(0, &PCM), Status::Accepted);
    entered.recv_timeout(Duration::from_secs(5)).unwrap();
    assert_eq!(w.offer(320, &PCM), Status::Accepted);
    assert_eq!(w.offer(640, &PCM), Status::Backpressure);
    assert_eq!(w.offer(640, &PCM), Status::Invalid);
    assert_eq!(w.stop(977, &[0; 17]), Status::Accepted);
    resume.send(()).unwrap();
    assert!(matches!(
        next(&w),
        Output::Utterance {
            event: Event::Started { id: 1, .. },
            ..
        }
    ));
    loop {
        match next(&w) {
            Output::Utterance {
                event: Event::Partial { id: 1, .. },
                ..
            } => {}
            Output::Utterance {
                event: Event::Cancelled { id: 1 },
                ..
            } => break,
            _ => panic!("unexpected event before gap"),
        }
    }
    assert!(matches!(
        next(&w),
        Output::Gap {
            start_sample: 640,
            end_sample: 960,
            reason: "missing_capture"
        }
    ));
    assert!(matches!(
        next(&w),
        Output::Utterance {
            event: Event::Started { id: 2, .. },
            ..
        }
    ));
    assert!(matches!(
        next(&w),
        Output::Utterance {
            event: Event::Final {
                id: 2,
                end_sample: 977,
                ..
            },
            provenance: Some(_)
        }
    ));
    assert!(matches!(
        next(&w),
        Output::Terminal {
            reason: "stopped",
            unresolved: None,
            ..
        }
    ));
}

#[test]
fn coalesces_partial_and_cancels_in_flight_on_reset() {
    let (gate, entered, resume) = gate(640);
    let w = open(
        Fake {
            gate: Some(gate),
            ..Fake::default()
        },
        4,
    );
    for start in [0, 320, 640, 960] {
        assert_eq!(w.offer(start, &PCM), Status::Accepted);
    }
    entered.recv_timeout(Duration::from_secs(5)).unwrap();
    assert!(matches!(
        next(&w),
        Output::Utterance {
            event: Event::Started { id: 1, .. },
            ..
        }
    ));
    assert!(matches!(
        next(&w),
        Output::Utterance {
            event: Event::Partial {
                id: 1,
                end_sample: 640,
                ..
            },
            ..
        }
    ));
    assert!(w.poll().is_none());
    assert_eq!(w.fence(Some(100)), Status::Accepted);
    assert_eq!(w.offer(1280, &PCM), Status::Unavailable);
    resume.send(()).unwrap();
    assert!(matches!(
        next(&w),
        Output::Utterance {
            event: Event::Cancelled { id: 1 },
            ..
        }
    ));
    assert!(matches!(
        next(&w),
        Output::Gap {
            start_sample: 640,
            end_sample: 1280,
            reason: "discarded_by_control"
        }
    ));
    assert!(matches!(
        next(&w),
        Output::Barrier {
            next_sample: 100,
            reset: true
        }
    ));
    assert_eq!(w.offer(100, &PCM), Status::Accepted);
    assert!(matches!(
        next(&w),
        Output::Utterance {
            event: Event::Started {
                id: 2,
                start_sample: 100,
                ..
            },
            ..
        }
    ));
    assert_eq!(w.fence(None), Status::Accepted);
    loop {
        match next(&w) {
            Output::Utterance {
                event: Event::Partial { id: 2, .. },
                ..
            } => {}
            Output::Utterance {
                event: Event::Cancelled { id: 2 },
                ..
            } => break,
            _ => panic!("unexpected event before cancel"),
        }
    }
    assert!(matches!(
        next(&w),
        Output::Barrier {
            next_sample: 420,
            reset: false
        }
    ));
}

#[test]
fn reliable_output_overflow_fails_closed() {
    let w = open(
        Fake {
            finalize_each: true,
            ..Fake::default()
        },
        128,
    );
    for i in 0..40 {
        if w.offer(i * 320, &PCM) == Status::Unavailable {
            break;
        }
    }
    let deadline = Instant::now() + Duration::from_secs(5);
    // Observe the terminal phase without draining any events.
    while w.offer(0, &PCM) != Status::Unavailable {
        assert!(Instant::now() < deadline);
        thread::sleep(Duration::from_millis(1));
    }
    let mut finals = 0;
    loop {
        match next(&w) {
            Output::Utterance {
                event: Event::Final { id, .. },
                ..
            } => {
                finals += 1;
                assert_eq!(id, finals);
            }
            Output::Utterance {
                event: Event::Started { .. },
                ..
            } => {}
            Output::Terminal {
                reason: "event_backpressure",
                unresolved: Some((from, to)),
                ..
            } => {
                assert!(from < to);
                break;
            }
            _ => panic!("unexpected event order"),
        }
    }
    assert_eq!(finals, 16);
}

#[test]
fn shutdown_joins_in_flight_worker() {
    let (gate, entered, resume) = gate(0);
    let w = open(
        Fake {
            gate: Some(gate),
            ..Fake::default()
        },
        1,
    );
    assert_eq!(w.offer(0, &PCM), Status::Accepted);
    entered.recv_timeout(Duration::from_secs(5)).unwrap();
    let (done, closed) = mpsc::sync_channel(1);
    let closer = thread::spawn(move || {
        drop(w);
        done.send(()).unwrap();
    });
    assert!(closed.recv_timeout(Duration::from_millis(25)).is_err());
    resume.send(()).unwrap();
    closed.recv_timeout(Duration::from_secs(5)).unwrap();
    closer.join().unwrap();
}
