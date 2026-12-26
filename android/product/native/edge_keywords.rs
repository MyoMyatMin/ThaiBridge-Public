// Linked only into product builds. The released probe ABI still uses the plain adapter.
use crate::{Boost, Entry, Head, Model};
use std::collections::HashSet;
use std::ffi::{c_char, CStr, CString};
use std::path::Path;
use std::ptr::null_mut;

#[no_mangle]
unsafe extern "C" fn tb_keywords_open(
    model: &mut Model,
    directory: *const c_char,
    list: *const c_char,
) -> *mut Vec<Entry> {
    let Ok(list) = CStr::from_ptr(list).to_str() else { return null_mut() };
    let Ok(directory) = CStr::from_ptr(directory).to_str() else { return null_mut() };
    if list.len() > 32_768 { return null_mut() }
    let mut seen = HashSet::new();
    let entries: Vec<_> = list.lines().filter_map(Entry::parse)
        .filter(|e| seen.insert(e.text.clone())).collect();
    if entries.is_empty() || entries.len() > 64 ||
        entries.iter().any(|e| e.spoken.len() > 3 || e.forms().any(|f| f.chars().count() > 120)) {
        return null_mut();
    }
    let Some(booster) = model.booster.as_mut() else { return null_mut() };
    let directory = Path::new(directory);
    let Ok(verifier) = crate::verify::Verifier::load(&directory.join("kws_verifier.json")) else { return null_mut() };
    let Ok(stage1) = crate::verify::Verifier::load(&directory.join("kws_verifier_stage1.json")) else { return null_mut() };
    if verifier.spotter != stage1.spotter { return null_mut() }
    booster.cfg = crate::pipeline::PipelineCfg {
        spotter: verifier.spotter,
        theta: Some(verifier.theta),
        theta_latin: Some(verifier.theta_latin),
        ..Default::default()
    };
    booster.translit = None;
    booster.verifier = Some(verifier);
    booster.stage1 = Some(stage1);
    Box::into_raw(Box::new(entries))
}

#[no_mangle]
unsafe extern "C" fn tb_keywords_close(entries: *mut Vec<Entry>) {
    if !entries.is_null() { drop(Box::from_raw(entries)); }
}

#[no_mangle]
unsafe extern "C" fn tb_pcm_keywords(
    model: &Model,
    pcm: *const i16,
    len: usize,
    entries: &Vec<Entry>,
    boosted: &mut *mut c_char,
) -> *mut c_char {
    *boosted = null_mut();
    if len == 0 { return null_mut() }
    let samples: Vec<_> = std::slice::from_raw_parts(pcm, len).iter()
        .map(|&value| f32::from(value) / 32768.0).collect();
    let Ok(result) = model.transcribe_full(&samples, Head::Transducer, Some(Boost {
        keywords: &[], tau: None, entries: Some(entries),
    })) else { return null_mut() };
    let original = model.tokenizer.decode(&result.tokens);
    let Ok(original_text) = CString::new(original.as_str()) else { return null_mut() };
    // The upstream pipeline can also normalize whitespace. Only use a changed
    // hypothesis when it has an acoustically verified keyword hit.
    if !result.keywords.is_empty() && result.text != original {
        let Ok(text) = CString::new(result.text) else { return null_mut() };
        *boosted = text.into_raw();
    }
    original_text.into_raw()
}
