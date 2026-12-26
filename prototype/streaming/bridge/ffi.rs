use super::adapter::{Sensitivity, StreamingAdapter, FRAME_SAMPLES};
use super::worker::{Provenance, Status, Worker};
use crate::Model;
use anyhow::{ensure, Context, Result};
use sha2::{Digest, Sha256};
use std::ffi::{c_char, CStr, CString};
use std::fs::{self, File};
use std::io::Read;
use std::path::Path;
use std::ptr;
use std::slice;
use std::sync::{Mutex, Once};

const CONFIG: &str = "0acb316e4b331b68b524df9c1317d16cac98c64a61e44e9e94993df6abf85791";
const WEIGHTS: &str = "0cd47396198fd854df9e51dae7e9bdab4fb5f0de9686c870f842f13dfa8c04e7";
static ATT_CONTEXT_LOCK: Mutex<()> = Mutex::new(());

fn load(pack: &Path, lookahead_ms: u32) -> Result<(Model, Provenance)> {
    for (name, expected) in [
        ("config.json", CONFIG),
        ("model.safetensors", WEIGHTS),
        (
            "tokenizer.json",
            "2468eed7cc48d209e2d1afb5c8a18a234321107766a6893d538672091e5f46ea",
        ),
        (
            "vocab.json",
            "c524fa728033dd2c1d88dbecda90706582eabbb28b4370a41381cd2705c7dfdc",
        ),
    ] {
        let path = pack.join(name);
        let metadata = fs::symlink_metadata(&path).with_context(|| format!("inspect {name}"))?;
        ensure!(
            metadata.is_file(),
            "expected a regular model file for {name}"
        );
        let mut file = File::open(path).with_context(|| format!("open {name}"))?;
        let mut hash = Sha256::new();
        let mut buffer = [0; 32 * 1024];
        loop {
            let count = file.read(&mut buffer)?;
            if count == 0 {
                break;
            }
            hash.update(&buffer[..count]);
        }
        let checksum = hash
            .finalize()
            .iter()
            .map(|byte| format!("{byte:02x}"))
            .collect::<String>();
        ensure!(checksum == expected, "checksum mismatch for {name}");
    }
    static INIT: Once = Once::new();
    INIT.call_once(|| {
        crate::tune_allocator();
        let threads = crate::pool::init(4);
        let _ = rayon::ThreadPoolBuilder::new()
            .num_threads(threads)
            .build_global();
    });
    let context = match lookahead_ms {
        0 => None,
        480 => Some("70,6"),
        960 => Some("130,12"),
        other => anyhow::bail!("unsupported streaming look-ahead {other} ms (expected 0, 480 or 960)"),
    };
    let model = {
        let _guard = ATT_CONTEXT_LOCK.lock().unwrap();
        let previous = std::env::var_os("TYPHOON_ATT_CONTEXT");
        if let Some(value) = context {
            std::env::set_var("TYPHOON_ATT_CONTEXT", value);
        }
        let loaded = Model::load(pack);
        if context.is_some() {
            match previous {
                Some(old) => std::env::set_var("TYPHOON_ATT_CONTEXT", old),
                None => std::env::remove_var("TYPHOON_ATT_CONTEXT"),
            }
        }
        loaded?
    };
    let config = model.stream_cfg().context("a causal pack is required")?;
    let provenance = Provenance {
        model: "typhoon-asr-edge-streaming",
        source_revision: "caca4873fdc8348e9cc6cac89d1090358510f2fb",
        runtime_revision: "0974c697eea4070981d3eb13adced1e06113a1d3",
        weights_sha256: WEIGHTS,
        config_sha256: CONFIG,
        lookahead_ms: (config.lookahead_s * 1000.0).round() as u32,
    };
    Ok((model, provenance))
}

/// See bridge.h for the pointer and threading contracts.
#[no_mangle]
pub unsafe extern "C" fn tb_capture_open(
    path: *const c_char,
    start: u64,
    capacity: u32,
    quiet: bool,
) -> *mut Worker {
    tb_capture_open_mode(path, start, capacity, quiet, 0)
}

#[no_mangle]
pub unsafe extern "C" fn tb_capture_open_mode(
    path: *const c_char,
    start: u64,
    capacity: u32,
    quiet: bool,
    lookahead_ms: u32,
) -> *mut Worker {
    if path.is_null() {
        return ptr::null_mut();
    }
    let Ok(path) = CStr::from_ptr(path).to_str() else {
        return ptr::null_mut();
    };
    if path.is_empty() {
        return ptr::null_mut();
    }
    let path = path.to_owned();
    let sensitivity = if quiet {
        Sensitivity::QuietSpeech
    } else {
        Sensitivity::Balanced
    };
    Worker::spawn(start, capacity as usize, move |runner| {
        let (model, provenance) = load(Path::new(&path), lookahead_ms)?;
        runner.run(StreamingAdapter::new(&model, sensitivity)?, provenance)
    })
    .map_or(ptr::null_mut(), |worker| Box::into_raw(Box::new(worker)))
}

#[no_mangle]
pub unsafe extern "C" fn tb_capture_offer(
    worker: *const Worker,
    start: u64,
    pcm: *const i16,
    count: u32,
) -> i32 {
    let Some(worker) = worker.as_ref() else {
        return Status::Invalid as i32;
    };
    if pcm.is_null() || count as usize != FRAME_SAMPLES {
        return Status::Invalid as i32;
    }
    worker.offer(start, slice::from_raw_parts(pcm, count as usize)) as i32
}

#[no_mangle]
pub unsafe extern "C" fn tb_capture_ingest(worker: *const Worker, start: u64, pcm: *const i16, count: u32) -> i32 {
    let Some(worker) = worker.as_ref() else { return Status::Invalid as i32 };
    if pcm.is_null() || !(1..=16_000).contains(&count) {
        return Status::Invalid as i32;
    }
    worker.ingest(start, slice::from_raw_parts(pcm, count as usize)) as i32
}

#[no_mangle]
pub unsafe extern "C" fn tb_capture_finish_input(worker: *const Worker) -> i32 {
    worker.as_ref().map_or(Status::Invalid, Worker::finish_input) as i32
}

#[no_mangle]
pub unsafe extern "C" fn tb_capture_fence(worker: *const Worker, reset: bool, sample: u64) -> i32 {
    worker
        .as_ref()
        .map_or(Status::Invalid, |w| w.fence(reset.then_some(sample))) as i32
}

#[no_mangle]
pub unsafe extern "C" fn tb_capture_stop(
    worker: *const Worker,
    end: u64,
    pcm: *const i16,
    count: u32,
) -> i32 {
    let Some(worker) = worker.as_ref() else {
        return Status::Invalid as i32;
    };
    if count as usize >= FRAME_SAMPLES || (count != 0 && pcm.is_null()) {
        return Status::Invalid as i32;
    }
    let tail = if count == 0 {
        &[][..]
    } else {
        slice::from_raw_parts(pcm, count as usize)
    };
    worker.stop(end, tail) as i32
}

#[no_mangle]
pub unsafe extern "C" fn tb_capture_poll(worker: *const Worker) -> *mut c_char {
    worker
        .as_ref()
        .and_then(Worker::poll)
        .and_then(|event| serde_json::to_vec(&event).ok())
        .and_then(|json| CString::new(json).ok())
        .map_or(ptr::null_mut(), CString::into_raw)
}

#[no_mangle]
pub unsafe extern "C" fn tb_capture_free(text: *mut c_char) {
    if !text.is_null() {
        drop(CString::from_raw(text));
    }
}

#[no_mangle]
pub unsafe extern "C" fn tb_capture_close(worker: *mut Worker) {
    if !worker.is_null() {
        drop(Box::from_raw(worker));
    }
}
