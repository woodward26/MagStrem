//! JNI entry points for `com.magstrem.core.nativecore.NativeBridge`.
//!
//! The boundary carries only primitives, one `InputStream` reference, one reused `byte[]` read buffer, a language
//! string, and flat `byte[]` batches back (see `wire`). Rust pulls the input itself: [`JavaSource`] calls
//! `InputStream.read(byte[], int, int)` into the reused array and copies what arrived, one call per chunk, so memory
//! stays bounded (a buffer and one batch) whatever the size of the playlist or guide. A Java exception thrown by the
//! stream (an `IOException` from the network) is left pending and reaches the Kotlin caller unchanged; a panic is caught
//! and becomes a `RuntimeException`; malformed XML becomes an `IllegalStateException`.

use crate::m3u::M3u;
use crate::wire::Wire;
use crate::xmltv::{Failure, Options, Window, Xmltv};
use jni::objects::{GlobalRef, JByteArray, JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jbyteArray, jint, jlong, JNI_TRUE};
use jni::JNIEnv;
use std::cell::Cell;
use std::io::{self, BufReader, Read};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr;

/// Bumped when the wire format or the entry points change; Kotlin refuses a library with another version.
const ABI_VERSION: jint = 1;
const CHUNK: usize = 64 * 1024;

thread_local! {
    /// The JNIEnv of the call in progress on this thread (set for the duration of `next`).
    static ENV: Cell<*mut jni::sys::JNIEnv> = const { Cell::new(ptr::null_mut()) };
}

struct JavaSource {
    stream: GlobalRef,
    buffer: GlobalRef,
    capacity: usize,
    scratch: Vec<i8>,
}

impl Read for JavaSource {
    fn read(&mut self, out: &mut [u8]) -> io::Result<usize> {
        let raw = ENV.with(Cell::get);
        if raw.is_null() {
            return Err(io::Error::other("no JNI call in progress"));
        }
        let mut env = unsafe { JNIEnv::from_raw(raw) }.map_err(|e| io::Error::other(e.to_string()))?;
        let want = out.len().min(self.capacity) as jint;
        if want == 0 {
            return Ok(0);
        }
        let n = env
            .call_method(self.stream.as_obj(), "read", "([BII)I", &[JValue::Object(self.buffer.as_obj()), JValue::Int(0), JValue::Int(want)])
            .and_then(|v| v.i())
            .map_err(|_| io::Error::other("the input stream failed"))?; // a Java exception is pending
        if n <= 0 {
            return Ok(0);
        }
        let n = n as usize;
        let array: &JByteArray = self.buffer.as_obj().into();
        self.scratch.resize(n, 0);
        env.get_byte_array_region(array, 0, &mut self.scratch[..n]).map_err(|e| io::Error::other(e.to_string()))?;
        // i8 → u8 is a reinterpretation of the same bytes.
        out[..n].copy_from_slice(unsafe { std::slice::from_raw_parts(self.scratch.as_ptr() as *const u8, n) });
        Ok(n)
    }
}

enum Parser {
    M3u(M3u<JavaSource>),
    Xmltv(Box<Xmltv<BufReader<JavaSource>>>),
}

struct Handle {
    parser: Parser,
    out: Wire,
}

fn source(env: &mut JNIEnv, stream: &JObject, buffer: &JByteArray) -> jni::errors::Result<JavaSource> {
    let capacity = env.get_array_length(buffer)? as usize;
    Ok(JavaSource { stream: env.new_global_ref(stream)?, buffer: env.new_global_ref(buffer)?, capacity: capacity.min(CHUNK).max(1), scratch: Vec::with_capacity(CHUNK) })
}

fn into_handle(h: Handle) -> jlong {
    Box::into_raw(Box::new(h)) as jlong
}

fn throw(env: &mut JNIEnv, class: &str, msg: &str) {
    if !env.exception_check().unwrap_or(true) {
        let _ = env.throw_new(class, msg);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_magstrem_core_nativecore_NativeBridge_abiVersion(_env: JNIEnv, _c: JClass) -> jint {
    ABI_VERSION
}

#[no_mangle]
pub extern "system" fn Java_com_magstrem_core_nativecore_NativeBridge_m3uOpen(mut env: JNIEnv, _c: JClass, stream: JObject, buffer: JByteArray) -> jlong {
    match source(&mut env, &stream, &buffer) {
        Ok(src) => into_handle(Handle { parser: Parser::M3u(M3u::new(src)), out: Wire::with_capacity(256 * 1024) }),
        Err(e) => {
            throw(&mut env, "java/lang/IllegalStateException", &format!("native M3U parser could not start: {e}"));
            0
        }
    }
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_magstrem_core_nativecore_NativeBridge_xmltvOpen(
    mut env: JNIEnv, _c: JClass, stream: JObject, buffer: JByteArray, has_window: jboolean, from: jlong, to: jlong, shift_millis: jlong, language: JString,
) -> jlong {
    let lang = if language.is_null() { None } else { env.get_string(&language).ok().map(|s| s.into()) };
    match source(&mut env, &stream, &buffer) {
        Ok(src) => {
            let opts = Options { window: if has_window == JNI_TRUE { Some(Window { from, to }) } else { None }, shift_millis, language: lang };
            into_handle(Handle { parser: Parser::Xmltv(Box::new(Xmltv::new(BufReader::with_capacity(CHUNK, src), opts))), out: Wire::with_capacity(256 * 1024) })
        }
        Err(e) => {
            throw(&mut env, "java/lang/IllegalStateException", &format!("native XMLTV parser could not start: {e}"));
            0
        }
    }
}

/// The next batch of records (at least one record unless the input has ended), or null once everything has been
/// returned. Blocks while the stream is read: call it off the main thread.
#[no_mangle]
pub extern "system" fn Java_com_magstrem_core_nativecore_NativeBridge_next(mut env: JNIEnv, _c: JClass, handle: jlong, max_records: jint) -> jbyteArray {
    if handle == 0 {
        throw(&mut env, "java/lang/IllegalStateException", "closed parser");
        return ptr::null_mut();
    }
    let h = unsafe { &mut *(handle as *mut Handle) };
    let max = max_records.max(1) as usize;
    ENV.with(|c| c.set(env.get_raw()));
    let result = catch_unwind(AssertUnwindSafe(|| {
        h.out.clear();
        match &mut h.parser {
            Parser::M3u(p) => p.next_batch(&mut h.out, max).map_err(Failure::Io),
            Parser::Xmltv(p) => p.next_batch(&mut h.out, max),
        }
    }));
    ENV.with(|c| c.set(ptr::null_mut()));
    match result {
        Ok(Ok(more)) => {
            if h.out.buf.is_empty() && !more {
                return ptr::null_mut();
            }
            match env.byte_array_from_slice(&h.out.buf) {
                Ok(a) => a.into_raw(),
                Err(_) => ptr::null_mut(), // OutOfMemoryError already thrown
            }
        }
        Ok(Err(Failure::Io(e))) => {
            // A failing stream leaves its Java exception pending: it reaches the caller as it was thrown.
            throw(&mut env, "java/io/IOException", &e.to_string());
            ptr::null_mut()
        }
        Ok(Err(Failure::Xml(e))) => {
            throw(&mut env, "java/lang/IllegalStateException", &format!("Malformed guide XML: {}", e.0));
            ptr::null_mut()
        }
        Err(_) => {
            throw(&mut env, "java/lang/RuntimeException", "native parser failed");
            ptr::null_mut()
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_magstrem_core_nativecore_NativeBridge_close(_env: JNIEnv, _c: JClass, handle: jlong) {
    if handle != 0 {
        drop(unsafe { Box::from_raw(handle as *mut Handle) });
    }
}
