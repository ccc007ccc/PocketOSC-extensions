//! An offline-only binding. The extension serializes model changes and recognition.
include!(concat!(env!("OUT_DIR"), "/engine.rs"));

// Keep the model and decoder behind the same process-local lock. No native handle crosses JNI.
use anyhow::{ensure, Context, Result};
use jni::{
    objects::{JByteArray, JObject, JString},
    sys::jstring,
    JNIEnv,
};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::Path;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

#[derive(Default)]
struct Recognizer {
    model: Option<Arc<model::Model>>,
    active: Option<Utterance>,
}

struct Utterance {
    stream: stream::Stream,
    samples: usize,
    preview_after: Instant,
    last: String,
}

impl Recognizer {
    fn load(&mut self, path: &Path) -> Result<()> {
        ensure!(self.active.is_none());
        self.model = Some(Arc::new(model::Model::load(path)?));
        Ok(())
    }

    fn begin(&mut self) -> Result<()> {
        ensure!(self.active.is_none());
        let model = self.model.clone().context("missing model")?;
        self.active = Some(Utterance {
            stream: stream::Stream::new(model),
            samples: 0,
            preview_after: Instant::now(),
            last: String::new(),
        });
        Ok(())
    }

    fn push(&mut self, pcm: &[i16]) -> Result<Option<String>> {
        ensure!((1..=320).contains(&pcm.len()));
        let current = self.active.as_mut().context("no stream")?;
        ensure!(current.samples + pcm.len() <= 16 * 16000);
        current.samples += pcm.len();
        current.stream.push(pcm);
        let start = Instant::now();
        if current.stream.fresh() < 30 || start < current.preview_after {
            return Ok(None);
        }
        let text = current.stream.partial();
        // Keep enough time to consume the queued frames even on a slower device.
        current.preview_after =
            Instant::now() + (start.elapsed() * 3).max(Duration::from_millis(160));
        if text.is_empty() || current.last == text {
            return Ok(None);
        }
        current.last.clone_from(&text);
        Ok(Some(text))
    }

    fn finish(&mut self) -> Result<String> {
        let current = self.active.take().context("no stream")?;
        if current.samples < 1600 {
            return Ok(String::new());
        }
        Ok(current.stream.finish())
    }
}

static ENGINE: Mutex<Recognizer> = Mutex::new(Recognizer {
    model: None,
    active: None,
});

// JNI exceptions carry only a fixed diagnostic. Drop the model on an engine panic.
fn invoke<'a, T: Default>(
    mut env: JNIEnv<'a>,
    work: impl FnOnce(&mut JNIEnv<'a>, &mut Recognizer) -> Result<T>,
) -> T {
    let mut engine = ENGINE.lock().unwrap_or_else(|e| e.into_inner());
    match catch_unwind(AssertUnwindSafe(|| work(&mut env, &mut engine))) {
        Ok(Ok(value)) => return value,
        Ok(Err(_)) => engine.active = None,
        Err(_) => *engine = Recognizer::default(),
    }
    let _ = env.throw_new(
        "java/lang/IllegalStateException",
        "Offline recognition failed",
    );
    T::default()
}

#[no_mangle]
pub extern "system" fn Java_io_pocketosc_extension_wetype_Native_load(
    env: JNIEnv,
    _: JObject,
    path: JString,
) {
    invoke(env, |env, engine| {
        let directory: String = env.get_string(&path)?.into();
        engine.load(Path::new(&directory))
    })
}

#[no_mangle]
pub extern "system" fn Java_io_pocketosc_extension_wetype_Native_begin(env: JNIEnv, _: JObject) {
    invoke(env, |_, engine| engine.begin())
}

#[no_mangle]
pub extern "system" fn Java_io_pocketosc_extension_wetype_Native_append(
    env: JNIEnv,
    _: JObject,
    bytes: JByteArray,
) -> jstring {
    invoke(env, |env, engine| {
        let len = env.get_array_length(&bytes)? as usize;
        ensure!((2..=640).contains(&len) && len % 2 == 0);
        let mut raw = [0i8; 640];
        let mut pcm = [0i16; 320];
        env.get_byte_array_region(&bytes, 0, &mut raw[..len])?;
        for (pair, sample) in raw[..len].as_chunks::<2>().0.iter().zip(pcm.iter_mut()) {
            *sample = i16::from_le_bytes([pair[0] as u8, pair[1] as u8]);
        }
        let preview = engine.push(&pcm[..len / 2])?;
        match preview {
            Some(text) => Ok(env.new_string(text)?.into_raw()),
            None => Ok(std::ptr::null_mut()),
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_io_pocketosc_extension_wetype_Native_finish(
    env: JNIEnv,
    _: JObject,
) -> jstring {
    invoke(env, |env, engine| {
        Ok(env.new_string(engine.finish()?)?.into_raw())
    })
}

#[no_mangle]
pub extern "system" fn Java_io_pocketosc_extension_wetype_Native_cancel(env: JNIEnv, _: JObject) {
    invoke(env, |_, engine| {
        engine.active = None;
        Ok(())
    })
}

#[no_mangle]
pub extern "system" fn Java_io_pocketosc_extension_wetype_Native_unload(env: JNIEnv, _: JObject) {
    invoke(env, |_, engine| {
        *engine = Recognizer::default();
        Ok(())
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_calls_out_of_order() {
        let mut engine = Recognizer::default();
        assert!(engine.begin().is_err());
        assert!(engine.push(&[0; 320]).is_err());
        assert!(engine.finish().is_err());
        assert!(engine.load(Path::new("nonexistent-model")).is_err());
    }

    #[test]
    #[ignore = "requires a verified model directory and a public or synthetic test utterance"]
    fn real_model() -> Result<()> {
        let mut engine = Recognizer::default();
        engine.load(Path::new(&std::env::var("WETYPE_TEST_MODEL")?))?;
        engine.begin()?;
        assert!(engine.begin().is_err());
        assert!(engine.push(&[]).is_err());
        assert!(engine.push(&[0; 321]).is_err());
        engine.push(&[0; 20])?;
        assert!(engine.finish()?.is_empty());
        engine.begin()?;
        let data = std::fs::read(std::env::var("WETYPE_TEST_PCM")?)?;
        ensure!(data.len() % 2 == 0);
        for frame in data.chunks(640) {
            let pcm: Vec<_> = frame
                .as_chunks::<2>()
                .0
                .iter()
                .map(|p| i16::from_le_bytes([p[0], p[1]]))
                .collect();
            engine.push(&pcm)?;
        }
        let result = engine.finish()?;
        assert!(!result.is_empty());
        if let Ok(word) = std::env::var("WETYPE_TEST_WORD") {
            assert!(result.contains(&word));
        }
        assert!(engine.finish().is_err());
        Ok(())
    }
}
