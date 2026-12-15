//! Streaming M3U / extended M3U parser: a port of the Kotlin `M3uParser` line loop, rule for rule.
//!
//! It reads lines from any `Read`, keeps only the entry being built, and writes finished records into a [`Wire`]
//! batch. What it decides here: line splitting and trimming, `#EXTM3U` and `#EXTINF` attributes (quoted, single
//! quoted, bare, commas in titles), `#EXTGRP`, URL validity and the skip reasons. What it passes through untouched, in
//! line order, for Kotlin to apply with its existing code: `#EXTVLCOPT`, `#KODIPROP` and `#EXTHTTP` lines (rare, and
//! carrying URL-decoding, JSON and DRM rules best kept in one place).

use crate::text::{kt_trim, kt_ws, starts_ci};
use crate::wire::Wire;
use std::io::{self, Read};

pub const TAG_HEADER: u8 = 1;
pub const TAG_ENTRY: u8 = 2;
pub const TAG_SKIP: u8 = 3;

pub const DIR_VLCOPT: u8 = 1;
pub const DIR_KODIPROP: u8 = 2;
pub const DIR_EXTHTTP: u8 = 3;

/// Lines with the same terminators as Java's `BufferedReader.readLine`: `\n`, `\r` or `\r\n`; the last line may
/// have none. Bytes are decoded as UTF-8, malformed sequences replaced (the Kotlin side decodes with REPLACE too).
pub struct Lines<R: Read> {
    src: R,
    buf: Vec<u8>,
    start: usize,
    end: usize,
    eof: bool,
    skip_lf: bool,
    line: Vec<u8>,
    lossy: String,
}

impl<R: Read> Lines<R> {
    fn text(&mut self) -> &str {
        match std::str::from_utf8(&self.line) {
            Ok(_) => unsafe { std::str::from_utf8_unchecked(&self.line) },
            Err(_) => {
                self.lossy = String::from_utf8_lossy(&self.line).into_owned();
                &self.lossy
            }
        }
    }

    pub fn new(src: R) -> Self {
        Lines { src, buf: vec![0; 64 * 1024], start: 0, end: 0, eof: false, skip_lf: false, line: Vec::with_capacity(512), lossy: String::new() }
    }

    fn fill(&mut self) -> io::Result<bool> {
        if self.eof {
            return Ok(false);
        }
        let n = loop {
            match self.src.read(&mut self.buf) {
                Ok(n) => break n,
                Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
                Err(e) => return Err(e),
            }
        };
        self.start = 0;
        self.end = n;
        if n == 0 {
            self.eof = true;
        }
        Ok(n > 0)
    }

    /// The next line (without its terminator), or None at the end. The text borrows an internal buffer (no
    /// allocation per line unless it is not valid UTF-8).
    pub fn next_line(&mut self) -> io::Result<Option<&str>> {
        self.line.clear();
        let mut any = false;
        loop {
            if self.start == self.end && !self.fill()? {
                return Ok(if any { Some(self.text()) } else { None });
            }
            if self.skip_lf {
                self.skip_lf = false;
                if self.buf[self.start] == b'\n' {
                    self.start += 1;
                    continue;
                }
            }
            let slice = &self.buf[self.start..self.end];
            match slice.iter().position(|&b| b == b'\n' || b == b'\r') {
                Some(i) => {
                    self.line.extend_from_slice(&slice[..i]);
                    if slice[i] == b'\r' {
                        self.skip_lf = true;
                    }
                    self.start += i + 1;
                    return Ok(Some(self.text()));
                }
                None => {
                    self.line.extend_from_slice(slice);
                    any = true;
                    self.start = self.end;
                }
            }
        }
    }
}

/// What has been read since the last URL. The #EXTINF part (title, duration, attributes) is kept already encoded, so
/// nothing is allocated per attribute.
#[derive(Default)]
struct Pending {
    has_title: bool,
    extinf: Wire,
    group: Option<String>,
    directives: Vec<(u8, String)>,
}

impl Pending {
    fn reset(&mut self) {
        self.has_title = false;
        self.extinf.clear();
        self.group = None;
        self.directives.clear();
    }
}

pub struct M3u<R: Read> {
    lines: Lines<R>,
    pending: Pending,
    line_no: i32,
    extinf_line: i32,
    finished: bool,
    pub entries: u32,
}

impl<R: Read> M3u<R> {
    pub fn new(src: R) -> Self {
        M3u { lines: Lines::new(src), pending: Pending::default(), line_no: 0, extinf_line: 0, finished: false, entries: 0 }
    }

    /// Parses until [out] holds at least [max_records] records or the input ends. Returns false once everything has
    /// been written (the batch may still hold the last records).
    pub fn next_batch(&mut self, out: &mut Wire, max_records: usize) -> io::Result<bool> {
        if self.finished {
            return Ok(false);
        }
        while out.records < max_records {
            let raw = match self.lines.next_line()? {
                Some(l) => l,
                None => {
                    if self.pending.has_title {
                        skip(out, self.extinf_line, "#EXTINF without a URL at end of file");
                    }
                    self.finished = true;
                    return Ok(false);
                }
            };
            self.line_no += 1;
            let line = kt_trim(raw).trim_start_matches('\u{FEFF}');
            if line.is_empty() {
                continue;
            }
            if starts_ci(line, "#EXTM3U") {
                let (attrs, _) = parse_attributes(&line[7..], false);
                out.tag(TAG_HEADER);
                write_map(out, &attrs);
            } else if starts_ci(line, "#EXTINF") {
                if self.pending.has_title {
                    skip(out, self.extinf_line, "#EXTINF without a URL");
                }
                match line.find(':') {
                    None => {
                        skip(out, self.line_no, "malformed #EXTINF");
                        continue;
                    }
                    Some(colon) => {
                        let e = &mut self.pending.extinf;
                        e.clear();
                        encode_extinf(&line[colon + 1..], e);
                        self.pending.has_title = true;
                        self.extinf_line = self.line_no;
                    }
                }
            } else if starts_ci(line, "#EXTGRP:") {
                let g = kt_trim(&line[8..]);
                self.pending.group = if g.is_empty() { None } else { Some(g.to_string()) };
            } else if starts_ci(line, "#EXTVLCOPT:") {
                self.pending.directives.push((DIR_VLCOPT, line[11..].to_string()));
            } else if starts_ci(line, "#KODIPROP:") {
                self.pending.directives.push((DIR_KODIPROP, line[10..].to_string()));
            } else if starts_ci(line, "#EXTHTTP:") {
                self.pending.directives.push((DIR_EXTHTTP, line[9..].to_string()));
            } else if line.starts_with('#') {
                // other directives and comments
            } else {
                match url_problem(line) {
                    Some(reason) => skip(out, self.line_no, &reason),
                    None => {
                        let p = &self.pending;
                        out.tag(TAG_ENTRY);
                        out.str(line);
                        if p.has_title {
                            out.buf.extend_from_slice(&p.extinf.buf); // title, duration, attributes
                        } else {
                            out.opt_str(None);
                            out.bool(false);
                            out.i64(0);
                            out.u32(0);
                        }
                        out.opt_str(p.group.as_deref());
                        out.u32(p.directives.len() as u32);
                        for (kind, raw) in &p.directives {
                            out.u8(*kind);
                            out.str(raw);
                        }
                        self.entries += 1;
                    }
                }
                self.pending.reset();
            }
        }
        Ok(true)
    }
}

fn skip(out: &mut Wire, line: i32, reason: &str) {
    out.tag(TAG_SKIP);
    out.i32(line);
    out.str(reason);
}

fn write_map<K: AsRef<str>, V: AsRef<str>>(out: &mut Wire, m: &[(K, V)]) {
    out.u32(m.len() as u32);
    for (k, v) in m {
        out.str(k.as_ref());
        out.str(v.as_ref());
    }
}

const SCHEMES: [&str; 12] = ["http", "https", "rtmp", "rtmps", "rtsp", "rtp", "udp", "srt", "mms", "mmsh", "file", "content"];

/// Kotlin `StreamUrls.problem`: null when usable, otherwise the reason (same words).
pub fn url_problem(line: &str) -> Option<String> {
    // `address|User-Agent=…&Referer=…`: only the address is checked (the headers often hold spaces).
    let url = line.split('|').next().unwrap_or(line).trim_end();
    let scheme = match url.find("://") {
        Some(i) => url[..i].to_lowercase(),
        None => String::new(),
    };
    if scheme.is_empty() {
        return Some("not a URL".to_string());
    }
    if !SCHEMES.contains(&scheme.as_str()) {
        return Some(format!("unsupported scheme '{scheme}'"));
    }
    // Kotlin counts UTF-16 units.
    if url.len() > 8192 && url.encode_utf16().count() > 8192 {
        return Some("URL too long".to_string());
    }
    // A space inside the address is sent encoded (%20), as other players do; a line break never belongs in one.
    if url.bytes().any(|b| b == b'\n' || b == b'\r') {
        return Some("URL contains whitespace".to_string());
    }
    None
}

/// `-1 tvg-id="x" group-title="News, World",Title, with comma` → title, duration and attributes, encoded as an
/// entry record carries them.
fn encode_extinf(body: &str, out: &mut Wire) {
    let i = body.bytes().take_while(|b| b.is_ascii_digit() || *b == b'-' || *b == b'.' || *b == b'+').count();
    // Kotlin: toDoubleOrNull()?.toLong() (truncates toward zero, saturates).
    let duration = parse_kotlin_double(&body[..i]).map(|d| d as i64);
    let rest = &body[i..];
    let (attrs, end) = parse_attributes(rest, true);
    let title = match end {
        Some(e) => &rest[e + 1..],
        None => "",
    };
    out.str(title);
    out.bool(duration.is_some());
    out.i64(duration.unwrap_or(0));
    write_map(out, &attrs);
}

/// The subset of Kotlin's `String.toDoubleOrNull()` the duration prefix can contain (digits, sign, dot).
fn parse_kotlin_double(s: &str) -> Option<f64> {
    if s.is_empty() {
        return None;
    }
    s.parse::<f64>().ok()
}

/// `key="value" key2='v' key3=bare` pairs (keys lower-cased; a repeated key keeps its first position and takes the
/// last value, like a LinkedHashMap). With [stop_at_comma], stops at the first comma outside quotes and returns its
/// byte index (the title follows it).
pub fn parse_attributes(s: &str, stop_at_comma: bool) -> (Vec<(std::borrow::Cow<'_, str>, &str)>, Option<usize>) {
    let mut out: Vec<(std::borrow::Cow<'_, str>, &str)> = Vec::new();
    let b = s.as_bytes();
    let n = b.len();
    let mut i = 0;
    // Whitespace check at byte i: returns the char's byte length when it is Kotlin whitespace.
    let ws_at = |i: usize| -> Option<usize> {
        let c = s[i..].chars().next()?;
        if kt_ws(c) { Some(c.len_utf8()) } else { None }
    };
    while i < n {
        let c = b[i];
        if c == b',' && stop_at_comma {
            return (out, Some(i));
        }
        if let Some(w) = ws_at(i) {
            i += w;
            continue;
        }
        let key_start = i;
        while i < n && b[i] != b'=' && ws_at(i).is_none() && !(stop_at_comma && b[i] == b',') {
            i += s[i..].chars().next().map(|c| c.len_utf8()).unwrap_or(1);
        }
        let raw_key = &s[key_start..i];
        let key: std::borrow::Cow<'_, str> = if raw_key.bytes().any(|b| b.is_ascii_uppercase() || b >= 0x80) { raw_key.to_lowercase().into() } else { raw_key.into() };
        if i < n && b[i] == b'=' {
            i += 1;
            let value: &str;
            if i < n && (b[i] == b'"' || b[i] == b'\'') {
                let quote = b[i];
                match b[i + 1..].iter().position(|&x| x == quote) {
                    None => {
                        value = &s[i + 1..];
                        i = n;
                    }
                    Some(rel) => {
                        let close = i + 1 + rel;
                        value = &s[i + 1..close];
                        i = close + 1;
                    }
                }
            } else {
                let v_start = i;
                while i < n && ws_at(i).is_none() && !(stop_at_comma && b[i] == b',') {
                    i += s[i..].chars().next().map(|c| c.len_utf8()).unwrap_or(1);
                }
                value = &s[v_start..i];
            }
            if !key.is_empty() {
                match out.iter_mut().find(|(k, _)| *k == key) {
                    Some(slot) => slot.1 = value,
                    None => out.push((key, value)),
                }
            }
        }
    }
    (out, None)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::wire::WireReader;

    #[derive(Debug, PartialEq)]
    enum Rec {
        Header(Vec<(String, String)>),
        Entry { url: String, title: Option<String>, duration: Option<i64>, attrs: Vec<(String, String)>, group: Option<String>, dirs: Vec<(u8, String)> },
        Skip(i32, String),
    }

    fn map(r: &mut WireReader) -> Vec<(String, String)> {
        (0..r.u32()).map(|_| (r.str(), r.str())).collect()
    }

    fn parse(text: &str) -> Vec<Rec> {
        let mut p = M3u::new(text.as_bytes());
        let mut out = Vec::new();
        loop {
            let mut w = Wire::default();
            let more = p.next_batch(&mut w, 3).unwrap();
            let mut r = WireReader::new(&w.buf);
            while !r.done() {
                out.push(match r.u8() {
                    TAG_HEADER => Rec::Header(map(&mut r)),
                    TAG_ENTRY => {
                        let url = r.str();
                        let title = r.opt_str();
                        let has = r.u8() == 1;
                        let d = r.i64();
                        let attrs = map(&mut r);
                        let group = r.opt_str();
                        let dirs = (0..r.u32()).map(|_| (r.u8(), r.str())).collect();
                        Rec::Entry { url, title, duration: if has { Some(d) } else { None }, attrs, group, dirs }
                    }
                    TAG_SKIP => Rec::Skip(r.i32(), r.str()),
                    t => panic!("tag {t}"),
                });
            }
            if !more {
                return out;
            }
        }
    }

    fn kv(a: &[(&str, &str)]) -> Vec<(String, String)> {
        a.iter().map(|(k, v)| (k.to_string(), v.to_string())).collect()
    }

    #[test]
    fn valid_playlist_with_quotes_commas_and_bare_values() {
        let r = parse("\u{FEFF}#EXTM3U url-tvg=\"http://g/x.xml\" catchup=shift\r\n#EXTINF:-1 tvg-id=\"a.uk\" group-title=\"News, World\" tvg-logo='http://l/a.png' tvg-chno=7,BBC One, HD  \r\nhttp://s/1.ts\n\n#EXTINF:120.9,Two\r#EXTGRP:Films\rhttp://s/2.m3u8\n");
        assert_eq!(r[0], Rec::Header(kv(&[("url-tvg", "http://g/x.xml"), ("catchup", "shift")])));
        assert_eq!(r[1], Rec::Entry {
            url: "http://s/1.ts".into(), title: Some("BBC One, HD".into()), duration: Some(-1),
            attrs: kv(&[("tvg-id", "a.uk"), ("group-title", "News, World"), ("tvg-logo", "http://l/a.png"), ("tvg-chno", "7")]),
            group: None, dirs: vec![],
        });
        assert_eq!(r[2], Rec::Entry { url: "http://s/2.m3u8".into(), title: Some("Two".into()), duration: Some(120), attrs: vec![], group: Some("Films".into()), dirs: vec![] });
        assert_eq!(r.len(), 3);
    }

    #[test]
    fn directives_pass_through_in_order_and_reset_after_each_url() {
        let r = parse("#EXTINF:-1,A\n#EXTVLCOPT:http-user-agent=UA/1\n#KODIPROP:inputstream.adaptive.license_type=clearkey\n#EXTHTTP:{\"Referer\":\"r\"}\nhttp://a\nhttp://b\n");
        match &r[0] { Rec::Entry { dirs, .. } => assert_eq!(dirs, &vec![(DIR_VLCOPT, "http-user-agent=UA/1".to_string()), (DIR_KODIPROP, "inputstream.adaptive.license_type=clearkey".to_string()), (DIR_EXTHTTP, "{\"Referer\":\"r\"}".to_string())]), _ => panic!() }
        assert_eq!(r[1], Rec::Entry { url: "http://b".into(), title: None, duration: None, attrs: vec![], group: None, dirs: vec![] });
    }

    #[test]
    fn malformed_lines_are_skipped_with_kotlin_reasons_and_line_numbers() {
        let r = parse("#EXTM3U\n#EXTINF no colon\n#EXTINF:-1,Orphan\n#EXTINF:-1,Next\nnot a url\nftp://x\n#EXTINF:-1,Last\n");
        assert_eq!(&r[1..], &[
            Rec::Skip(2, "malformed #EXTINF".into()),
            Rec::Skip(3, "#EXTINF without a URL".into()),
            Rec::Skip(5, "not a URL".into()),
            Rec::Skip(6, "unsupported scheme 'ftp'".into()),
            Rec::Skip(7, "#EXTINF without a URL at end of file".into()),
        ]);
    }

    #[test]
    fn spaces_in_the_address_and_pipe_headers_are_kept_for_kotlin_to_split() {
        assert_eq!(url_problem("http://h/a b.ts"), None);
        assert_eq!(url_problem("http://h/1.ts|User-Agent=Mozilla/5.0 (Linux; Android 12)&Referer=http://s/"), None);
        assert_eq!(url_problem("ftp://h/1.ts|User-Agent=x"), Some("unsupported scheme 'ftp'".to_string()));
        assert_eq!(url_problem("not a url|User-Agent=http://x"), Some("not a URL".to_string()));
        let r = parse("#EXTINF:-1,One\nhttp://h/1.ts|User-Agent=A B\n");
        assert_eq!(r[0], Rec::Entry { url: "http://h/1.ts|User-Agent=A B".into(), title: Some("One".into()), duration: Some(-1), attrs: vec![], group: None, dirs: vec![] });
    }

    #[test]
    fn empty_and_header_only_playlists() {
        assert!(parse("").is_empty());
        assert!(parse("\n\n   \n").is_empty());
        assert_eq!(parse("#EXTM3U"), vec![Rec::Header(vec![])]);
    }

    #[test]
    fn attribute_edge_cases() {
        // Unclosed quote takes the rest; duplicate key keeps first place, last value; bare value stops at comma.
        let owned = |v: Vec<(std::borrow::Cow<str>, &str)>| v.into_iter().map(|(k, v)| (k.into_owned(), v.to_string())).collect::<Vec<_>>();
        let (a, end) = parse_attributes(" a=\"1\" b=x A=2 c=\"open,", true);
        assert_eq!(owned(a), kv(&[("a", "2"), ("b", "x"), ("c", "open,")]));
        assert_eq!(end, None);
        let (a, end) = parse_attributes("k=v,Title", true);
        assert_eq!((owned(a), end), (kv(&[("k", "v")]), Some(3)));
        // Non-breaking space separates attributes, as Kotlin's isWhitespace does.
        let (a, _) = parse_attributes("x=1\u{A0}y=2", false);
        assert_eq!(owned(a), kv(&[("x", "1"), ("y", "2")]));
    }

    #[test]
    fn invalid_utf8_is_replaced_not_fatal() {
        let mut bytes = b"#EXTINF:-1,Caf".to_vec();
        bytes.push(0xE9); // Latin-1 é in a UTF-8 file
        bytes.extend_from_slice(b"\nhttp://x\n");
        let mut p = M3u::new(&bytes[..]);
        let mut w = Wire::default();
        p.next_batch(&mut w, 100).unwrap();
        let mut r = WireReader::new(&w.buf);
        assert_eq!(r.u8(), TAG_ENTRY);
        r.str();
        assert_eq!(r.opt_str().unwrap(), "Caf\u{FFFD}");
    }

    #[test]
    fn line_split_across_reads() {
        // A reader that returns one byte at a time: \r\n split across reads must still be one terminator.
        struct OneByte<'a>(&'a [u8]);
        impl Read for OneByte<'_> {
            fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
                if self.0.is_empty() { return Ok(0); }
                buf[0] = self.0[0];
                self.0 = &self.0[1..];
                Ok(1)
            }
        }
        let mut p = M3u::new(OneByte(b"#EXTINF:-1,A\r\nhttp://a\r\n#EXTINF:-1,B\r\nhttp://b"));
        let mut w = Wire::default();
        p.next_batch(&mut w, 100).unwrap();
        assert_eq!(p.entries, 2);
        assert_eq!(p.line_no, 4); // no phantom empty lines from \r\n
    }
}
