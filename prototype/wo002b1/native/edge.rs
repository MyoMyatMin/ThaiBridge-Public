// App-only adapter added to a private build copy of the pinned Edge source.
use crate::{read_wav_16k, Head, Model};
use std::ffi::{c_char, CStr, CString};
use std::path::Path;
use std::ptr::null_mut;
use std::slice;
use std::sync::Once;

static SETUP: Once = Once::new();

#[no_mangle]
unsafe extern "C" fn tb_open(path: *const c_char) -> *mut Model {
    SETUP.call_once(|| {
        std::env::set_var("TYPHOON_PATCH", "off");
        crate::tune_allocator();
        let threads = crate::pool::init(4);
        let _ = rayon::ThreadPoolBuilder::new().num_threads(threads).build_global();
    });
    let Ok(path) = CStr::from_ptr(path).to_str() else { return null_mut() };
    Model::load(Path::new(path)).map(|model| Box::into_raw(Box::new(model))).unwrap_or(null_mut())
}

#[no_mangle]
unsafe extern "C" fn tb_close(model: *mut Model) {
    if !model.is_null() {
        drop(Box::from_raw(model));
    }
}

fn decode(model: &Model, samples: &[f32]) -> *mut c_char {
    model.transcribe_full(samples, Head::Transducer, None)
        .ok().and_then(|t| CString::new(t.text).ok()).map(CString::into_raw).unwrap_or(null_mut())
}

#[no_mangle]
unsafe extern "C" fn tb_wav(model: *const Model, path: *const c_char) -> *mut c_char {
    let Ok(path) = CStr::from_ptr(path).to_str() else { return null_mut() };
    match read_wav_16k(Path::new(path)) {
        Ok(samples) => decode(&*model, &samples),
        Err(_) => null_mut(),
    }
}

#[no_mangle]
unsafe extern "C" fn tb_pcm(model: *const Model, pcm: *const i16, len: usize) -> *mut c_char {
    if len == 0 {
        return null_mut();
    }
    let samples: Vec<f32> = slice::from_raw_parts(pcm, len).iter()
        .map(|&sample| f32::from(sample) / 32768.0)
        .collect();
    decode(&*model, &samples)
}

#[no_mangle]
unsafe extern "C" fn tb_free(text: *mut c_char) {
    if !text.is_null() {
        drop(CString::from_raw(text));
    }
}
