//! The binary format records cross the JNI boundary in: a flat byte array, little-endian, no allocation per field on
//! the Rust side beyond the buffer. Kotlin's `Wire` reader mirrors it.
//!
//! record  = tag:u8 fields...
//! string  = len:u32 bytes (UTF-8); len 0xFFFF_FFFF = null
//! i32/i64 = little-endian; bool = u8 (0/1)
//! list    = count:u32 items...

pub const NULL_LEN: u32 = u32::MAX;

#[derive(Default)]
pub struct Wire {
    pub buf: Vec<u8>,
    pub records: usize,
}

impl Wire {
    pub fn with_capacity(n: usize) -> Self {
        Wire { buf: Vec::with_capacity(n), records: 0 }
    }
    pub fn clear(&mut self) {
        self.buf.clear();
        self.records = 0;
    }
    pub fn tag(&mut self, t: u8) {
        self.buf.push(t);
        self.records += 1;
    }
    pub fn u8(&mut self, v: u8) {
        self.buf.push(v);
    }
    pub fn u32(&mut self, v: u32) {
        self.buf.extend_from_slice(&v.to_le_bytes());
    }
    pub fn i32(&mut self, v: i32) {
        self.buf.extend_from_slice(&v.to_le_bytes());
    }
    pub fn i64(&mut self, v: i64) {
        self.buf.extend_from_slice(&v.to_le_bytes());
    }
    pub fn bool(&mut self, v: bool) {
        self.buf.push(v as u8);
    }
    pub fn str(&mut self, s: &str) {
        self.u32(s.len() as u32);
        self.buf.extend_from_slice(s.as_bytes());
    }
    pub fn opt_str(&mut self, s: Option<&str>) {
        match s {
            Some(s) => self.str(s),
            None => self.u32(NULL_LEN),
        }
    }
}

/// Reads the format back (tests only; Kotlin has its own reader).
#[cfg(test)]
pub struct WireReader<'a> {
    pub b: &'a [u8],
    pub at: usize,
}

#[cfg(test)]
impl<'a> WireReader<'a> {
    pub fn new(b: &'a [u8]) -> Self {
        WireReader { b, at: 0 }
    }
    pub fn done(&self) -> bool {
        self.at >= self.b.len()
    }
    pub fn u8(&mut self) -> u8 {
        self.at += 1;
        self.b[self.at - 1]
    }
    pub fn u32(&mut self) -> u32 {
        let v = u32::from_le_bytes(self.b[self.at..self.at + 4].try_into().unwrap());
        self.at += 4;
        v
    }
    pub fn i32(&mut self) -> i32 {
        self.u32() as i32
    }
    pub fn i64(&mut self) -> i64 {
        let v = i64::from_le_bytes(self.b[self.at..self.at + 8].try_into().unwrap());
        self.at += 8;
        v
    }
    pub fn opt_str(&mut self) -> Option<String> {
        let n = self.u32();
        if n == NULL_LEN {
            return None;
        }
        let s = String::from_utf8(self.b[self.at..self.at + n as usize].to_vec()).unwrap();
        self.at += n as usize;
        Some(s)
    }
    pub fn str(&mut self) -> String {
        self.opt_str().unwrap()
    }
}
