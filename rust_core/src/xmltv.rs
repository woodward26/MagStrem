//! Streaming XMLTV parser: a port of the Kotlin `XmltvParser`, rule for rule, on quick-xml's pull reader. Memory is
//! one element at a time (plus programmes waiting for a stop time, one per channel at most).
//!
//! Like the Kotlin parser: timestamps `yyyyMMddHHmm[ss] [±HHMM]` (no offset = UTC), a time shift, a window outside
//! which programmes are counted and dropped, programmes without `stop` closed by the channel's next programme (or one
//! hour at the end), the title in the preferred language when there is one, the first sub-title, description and icon,
//! distinct categories, episode numbers (`onscreen` preferred, `xmltv_ns` made readable), live/new/premiere flags.
//! Unlike a lenient reader, a document that ends inside an element is an error, as it is for the Kotlin parser: a guide
//! cut off mid-download must fail rather than replace a complete one.

use crate::text::kt_trim;
use crate::wire::Wire;
use quick_xml::events::{BytesStart, Event};
use quick_xml::Reader;
use std::collections::HashMap;
use std::io::{self, BufRead};

pub const TAG_CHANNEL: u8 = 10;
pub const TAG_PROGRAMME: u8 = 11;
pub const TAG_REPORT: u8 = 12;

/// The most text kept from one element (a title, a description...). A damaged guide can run one entry to megabytes;
/// stored whole, a single programme row outgrows what Android can read back from the database and the guide fails.
pub const MAX_TEXT_BYTES: usize = 16 * 1024;
/// The most categories kept for one programme.
pub const MAX_CATEGORIES: usize = 16;

#[derive(Clone, Copy)]
pub struct Window {
    pub from: i64,
    pub to: i64,
}

pub struct Options {
    pub window: Option<Window>,
    pub shift_millis: i64,
    pub language: Option<String>,
}

#[derive(Clone, Debug, PartialEq)]
pub struct Programme {
    pub channel: String,
    pub start: i64,
    pub stop: i64,
    pub title: String,
    pub sub_title: Option<String>,
    pub description: Option<String>,
    pub categories: Vec<String>,
    pub episode: Option<String>,
    pub icon: Option<String>,
    pub live: bool,
    pub new: bool,
}

#[derive(Default, Debug, PartialEq)]
pub struct Report {
    pub channels: i32,
    pub programmes: i32,
    pub outside: i32,
    pub malformed: i32,
}

pub struct Xmltv<R: BufRead> {
    reader: Reader<R>,
    buf: Vec<u8>,
    scratch: Vec<u8>,
    opts: Options,
    open_ended: HashMap<String, Programme>,
    depth: usize,
    pub report: Report,
    finished: bool,
}

#[derive(Debug)]
pub struct XmlError(pub String);

impl From<quick_xml::Error> for XmlError {
    fn from(e: quick_xml::Error) -> Self {
        XmlError(e.to_string())
    }
}

/// An I/O error from the source (passed back as is: on Android, a Java exception already pending) or malformed XML.
pub enum Failure {
    Io(io::Error),
    Xml(XmlError),
}

fn fail(e: quick_xml::Error) -> Failure {
    match e {
        quick_xml::Error::Io(io) => Failure::Io(io::Error::new(io.kind(), io.to_string())),
        other => Failure::Xml(XmlError(other.to_string())),
    }
}

impl<R: BufRead> Xmltv<R> {
    pub fn new(src: R, opts: Options) -> Self {
        let mut reader = Reader::from_reader(src);
        let c = reader.config_mut();
        c.trim_text(false);
        c.expand_empty_elements = false;
        Xmltv { reader, buf: Vec::with_capacity(4096), scratch: Vec::with_capacity(4096), opts, open_ended: HashMap::new(), depth: 0, report: Report::default(), finished: false }
    }

    fn emit(&mut self, out: &mut Wire, p: Programme) {
        if let Some(w) = self.opts.window {
            if p.stop <= w.from || p.start >= w.to {
                self.report.outside += 1;
                return;
            }
        }
        write_programme(out, &p);
        self.report.programmes += 1;
    }

    /// Parses until [out] holds at least [max_records] records or the document ends (then the open-ended programmes
    /// and the report follow). Returns false once everything has been written.
    pub fn next_batch(&mut self, out: &mut Wire, max_records: usize) -> Result<bool, Failure> {
        if self.finished {
            return Ok(false);
        }
        while out.records < max_records {
            self.buf.clear();
            let ev = self.reader.read_event_into(&mut self.buf).map_err(fail)?;
            match ev {
                Event::Start(e) => {
                    self.depth += 1;
                    let e = e.into_owned();
                    match e.name().as_ref() {
                        b"channel" => self.channel(out, &e, false)?,
                        b"programme" => self.programme(out, &e, false)?,
                        _ => {}
                    }
                }
                Event::Empty(e) => {
                    let e = e.into_owned();
                    match e.name().as_ref() {
                        b"channel" => self.channel(out, &e, true)?,
                        b"programme" => self.programme(out, &e, true)?,
                        _ => {}
                    }
                }
                Event::End(_) => self.depth = self.depth.saturating_sub(1),
                Event::Eof => {
                    if self.depth > 0 {
                        return Err(Failure::Xml(XmlError("the guide ends inside an element (cut off?)".into())));
                    }
                    let mut rest: Vec<Programme> = self.open_ended.drain().map(|(_, p)| p).collect();
                    rest.sort_by(|a, b| a.channel.cmp(&b.channel)); // deterministic order
                    for mut p in rest {
                        p.stop = p.start + 3_600_000;
                        self.emit(out, p);
                    }
                    out.tag(TAG_REPORT);
                    out.i32(self.report.channels);
                    out.i32(self.report.programmes);
                    out.i32(self.report.outside);
                    out.i32(self.report.malformed);
                    self.finished = true;
                    return Ok(false);
                }
                _ => {}
            }
        }
        Ok(true)
    }

    fn channel(&mut self, out: &mut Wire, e: &BytesStart, empty: bool) -> Result<(), Failure> {
        let id = attr(e, b"id").map(|s| kt_trim(&s).to_string());
        let mut names: Vec<String> = Vec::new();
        let mut icon: Option<String> = None;
        if !empty {
            // Children until the channel's end tag, at any depth (as the Kotlin loop matches by name).
            let mut level = 1usize;
            loop {
                self.scratch.clear();
                let ev = self.reader.read_event_into(&mut self.scratch).map_err(fail)?;
                match ev {
                    Event::Start(c) => {
                        let c = c.into_owned();
                        match c.name().as_ref() {
                            b"display-name" => {
                                let t = self.read_text()?;
                                if !t.is_empty() && !names.contains(&t) { names.push(t); }
                            }
                            b"icon" => { if icon.is_none() { icon = attr(&c, b"src"); } level += 1; }
                            _ => level += 1,
                        }
                    }
                    Event::Empty(c) => {
                        if c.name().as_ref() == b"icon" && icon.is_none() { icon = attr(&c, b"src"); }
                        // An empty display-name has no text: nothing to add.
                    }
                    Event::End(_) => {
                        level -= 1;
                        if level == 0 { break; }
                    }
                    Event::Eof => return Err(Failure::Xml(XmlError("the guide ends inside a channel".into()))),
                    _ => {}
                }
            }
            self.depth -= 1;
        }
        match id {
            Some(id) if !id.is_empty() => {
                out.tag(TAG_CHANNEL);
                out.str(&id);
                out.u32(names.len() as u32);
                for n in &names { out.str(n); }
                out.opt_str(icon.as_deref());
                self.report.channels += 1;
            }
            _ => self.report.malformed += 1,
        }
        Ok(())
    }

    fn programme(&mut self, out: &mut Wire, e: &BytesStart, empty: bool) -> Result<(), Failure> {
        let shift = self.opts.shift_millis;
        let start = parse_time(attr(e, b"start").as_deref()).map(|t| t + shift);
        let stop = parse_time(attr(e, b"stop").as_deref()).map(|t| t + shift);
        let channel = attr(e, b"channel").map(|s| kt_trim(&s).to_string());
        let clearly_outside = match (self.opts.window, start, stop) {
            (Some(w), Some(s), Some(t)) => t <= w.from || s >= w.to,
            _ => false,
        };
        let bad = start.is_none() || channel.as_deref().map_or(true, str::is_empty) || matches!((start, stop), (Some(s), Some(t)) if t <= s);
        if bad || clearly_outside {
            if bad { self.report.malformed += 1 } else { self.report.outside += 1 }
            if !empty { self.skip_element()?; }
            return Ok(());
        }
        let (start, channel) = (start.unwrap(), channel.unwrap());
        let body = if empty { Body::default() } else { self.read_body()? };
        let Some(title) = body.title else {
            self.report.malformed += 1;
            return Ok(());
        };
        if let Some(mut prev) = self.open_ended.remove(&channel) {
            prev.stop = start.max(prev.start + 60_000);
            self.emit(out, prev);
        }
        let p = Programme {
            channel: channel.clone(), start, stop: stop.unwrap_or(start), title, sub_title: body.sub_title, description: body.description,
            categories: body.categories, episode: body.episode, icon: body.icon, live: body.live, new: body.new,
        };
        if stop.is_none() { self.open_ended.insert(channel, p); } else { self.emit(out, p); }
        Ok(())
    }

    fn read_body(&mut self) -> Result<Body, Failure> {
        let lang = self.opts.language.clone();
        let mut b = Body::default();
        let mut level = 1usize;
        loop {
            self.scratch.clear();
            let ev = self.reader.read_event_into(&mut self.scratch).map_err(fail)?;
            let (c, is_empty) = match ev {
                Event::Start(c) => (c.into_owned(), false),
                Event::Empty(c) => (c.into_owned(), true),
                Event::End(_) => {
                    level -= 1;
                    if level == 0 { break; }
                    continue;
                }
                Event::Eof => return Err(Failure::Xml(XmlError("the guide ends inside a programme".into()))),
                _ => continue,
            };
            // Elements whose text is read consume their own end tag; others count towards the nesting level.
            let name = c.name().as_ref().to_vec();
            let text = |this: &mut Self| -> Result<String, Failure> { if is_empty { Ok(String::new()) } else { this.read_text() } };
            match name.as_slice() {
                b"title" => {
                    let l = attr(&c, b"lang");
                    let t = text(self)?;
                    let matches = lang.as_deref().is_some_and(|want| l.as_deref().is_some_and(|got| got.eq_ignore_ascii_case(want)));
                    if !t.is_empty() && (b.title.is_none() || (matches && !b.title_lang_matched)) {
                        b.title = Some(t);
                        b.title_lang_matched = matches;
                    }
                }
                b"sub-title" => { let t = text(self)?; if b.sub_title.is_none() && !t.is_empty() { b.sub_title = Some(t); } }
                b"desc" => { let t = text(self)?; if b.description.is_none() && !t.is_empty() { b.description = Some(t); } }
                b"category" => {
                    let t = text(self)?;
                    if !t.is_empty() && b.categories.len() < MAX_CATEGORIES && !b.categories.contains(&t) { b.categories.push(t); }
                }
                b"episode-num" => {
                    let system = attr(&c, b"system");
                    let t = text(self)?;
                    let formatted = if system.as_deref() == Some("xmltv_ns") { format_xmltv_ns(&t) } else if t.is_empty() { None } else { Some(t) };
                    if b.episode.is_none() || system.as_deref() == Some("onscreen") {
                        if formatted.is_some() { b.episode = formatted; }
                    }
                }
                _ => {
                    match name.as_slice() {
                        b"icon" => if b.icon.is_none() { b.icon = attr(&c, b"src"); },
                        b"live" => b.live = true,
                        b"new" | b"premiere" => b.new = true,
                        _ => {}
                    }
                    if !is_empty { level += 1; }
                }
            }
        }
        self.depth -= 1;
        Ok(b)
    }

    /// All text and CDATA inside the current element (nested elements included), trimmed; consumes its end tag.
    fn read_text(&mut self) -> Result<String, Failure> {
        let mut s = String::new();
        let mut level = 1usize;
        let mut tbuf = Vec::new();
        loop {
            tbuf.clear();
            match self.reader.read_event_into(&mut tbuf).map_err(fail)? {
                Event::Text(t) => match t.unescape() {
                    Ok(u) => push_capped(&mut s, &u),
                    Err(_) => push_capped(&mut s, &String::from_utf8_lossy(t.as_ref())),
                },
                Event::CData(c) => push_capped(&mut s, &String::from_utf8_lossy(c.as_ref())),
                Event::Start(_) => level += 1,
                Event::End(_) => {
                    level -= 1;
                    if level == 0 { break; }
                }
                Event::Eof => return Err(Failure::Xml(XmlError("the guide ends inside an element".into()))),
                _ => {}
            }
        }
        // XML end-of-line handling (XML 1.0 §2.11): "\r\n" and a lone "\r" are read as "\n", as an XmlPullParser does.
        if s.contains('\r') {
            s = s.replace("\r\n", "\n").replace('\r', "\n");
        }
        Ok(kt_trim(&s).to_string())
    }

    fn skip_element(&mut self) -> Result<(), Failure> {
        let mut level = 1usize;
        loop {
            self.scratch.clear();
            match self.reader.read_event_into(&mut self.scratch).map_err(fail)? {
                Event::Start(_) => level += 1,
                Event::End(_) => {
                    level -= 1;
                    if level == 0 { break; }
                }
                Event::Eof => return Err(Failure::Xml(XmlError("the guide ends inside a programme".into()))),
                _ => {}
            }
        }
        self.depth -= 1;
        Ok(())
    }
}

#[derive(Default)]
struct Body {
    title: Option<String>,
    title_lang_matched: bool,
    sub_title: Option<String>,
    description: Option<String>,
    categories: Vec<String>,
    episode: Option<String>,
    icon: Option<String>,
    live: bool,
    new: bool,
}

/// Appends [t] to [s] up to [MAX_TEXT_BYTES] in all, cut on a character boundary; the rest is dropped.
fn push_capped(s: &mut String, t: &str) {
    let room = MAX_TEXT_BYTES.saturating_sub(s.len());
    if t.len() <= room {
        s.push_str(t);
        return;
    }
    let mut end = room;
    while !t.is_char_boundary(end) { end -= 1; }
    s.push_str(&t[..end]);
}

fn attr(e: &BytesStart, name: &[u8]) -> Option<String> {
    let a = e.try_get_attribute(name).ok().flatten()?;
    Some(match a.unescape_value() {
        Ok(v) => v.into_owned(),
        Err(_) => String::from_utf8_lossy(&a.value).into_owned(),
    })
}

fn write_programme(out: &mut Wire, p: &Programme) {
    out.tag(TAG_PROGRAMME);
    out.str(&p.channel);
    out.i64(p.start);
    out.i64(p.stop);
    out.str(&p.title);
    out.opt_str(p.sub_title.as_deref());
    out.opt_str(p.description.as_deref());
    out.u32(p.categories.len() as u32);
    for c in &p.categories { out.str(c); }
    out.opt_str(p.episode.as_deref());
    out.opt_str(p.icon.as_deref());
    out.bool(p.live);
    out.bool(p.new);
}

/// `20261106213000 +0100`, `202611062130 -0500`, `20261106213000+0000`, `20261106213000` (UTC) → epoch millis.
/// Same rules as Kotlin `XmltvParser.parseTime`, including what it rejects.
pub fn parse_time(raw: Option<&str>) -> Option<i64> {
    let s = kt_trim(raw?);
    let digits_len = s.bytes().take_while(u8::is_ascii_digit).count();
    let d = &s[..digits_len];
    if d.len() < 12 {
        return None;
    }
    let num = |a: usize, b: usize| d[a..b].parse::<i64>().ok();
    let (y, mo, da, h, mi) = (num(0, 4)?, num(4, 6)?, num(6, 8)?, num(8, 10)?, num(10, 12)?);
    let se = if d.len() >= 14 { num(12, 14)? } else { 0 };
    if !(1..=12).contains(&mo) || da < 1 || da > days_in_month(y, mo) || h > 23 || mi > 59 || se > 59 {
        return None;
    }
    let rest = kt_trim(&s[digits_len..]);
    let rb = rest.as_bytes();
    let offset_seconds = if rb.len() >= 5 && (rb[0] == b'+' || rb[0] == b'-') {
        let sign = if rb[0] == b'-' { -1 } else { 1 };
        // Kotlin's toInt() on two characters: a sign or junk there makes the whole time invalid.
        let hh: i64 = rest.get(1..3)?.parse::<i32>().ok()? as i64;
        let mm: i64 = rest.get(3..5)?.parse::<i32>().ok()? as i64;
        let total = sign * (hh * 3600 + mm * 60);
        if total.abs() > 18 * 3600 {
            return None;
        }
        total
    } else {
        0
    };
    let days = days_from_civil(y, mo, da);
    Some((days * 86_400 + h * 3600 + mi * 60 + se - offset_seconds) * 1000)
}

fn days_in_month(y: i64, m: i64) -> i64 {
    match m {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        _ => if (y % 4 == 0 && y % 100 != 0) || y % 400 == 0 { 29 } else { 28 },
    }
}

/// Days since 1970-01-01 (proleptic Gregorian), Howard Hinnant's algorithm.
fn days_from_civil(y: i64, m: i64, d: i64) -> i64 {
    let y = if m <= 2 { y - 1 } else { y };
    let era = if y >= 0 { y } else { y - 399 } / 400;
    let yoe = y - era * 400;
    let mp = (m + 9) % 12;
    let doy = (153 * mp + 2) / 5 + d - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

/// xmltv_ns is zero-based "season.episode.part" with optional "/total": "0.4.0/1" → "S1 E5" (Kotlin `formatXmltvNs`).
pub fn format_xmltv_ns(raw: &str) -> Option<String> {
    let parts: Vec<&str> = raw.split('.').collect();
    if parts.len() < 2 {
        return None;
    }
    let num = |p: &str| kt_trim(p.split('/').next().unwrap_or("")).parse::<i32>().ok().and_then(|n| n.checked_add(1));
    match (num(parts[0]), num(parts[1])) {
        (Some(s), Some(e)) => Some(format!("S{s} E{e}")),
        (None, Some(e)) => Some(format!("E{e}")),
        (Some(s), None) => Some(format!("S{s}")),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::wire::WireReader;

    #[derive(Debug, PartialEq)]
    enum Rec { Channel(String, Vec<String>, Option<String>), Programme(Programme), Report(Report) }

    fn parse_with(xml: &str, opts: Options) -> Result<Vec<Rec>, String> {
        let mut p = Xmltv::new(xml.as_bytes(), opts);
        let mut out = Vec::new();
        loop {
            let mut w = Wire::default();
            let more = match p.next_batch(&mut w, 2) {
                Ok(m) => m,
                Err(Failure::Xml(e)) => return Err(e.0),
                Err(Failure::Io(e)) => return Err(e.to_string()),
            };
            let mut r = WireReader::new(&w.buf);
            while !r.done() {
                out.push(match r.u8() {
                    TAG_CHANNEL => Rec::Channel(r.str(), (0..r.u32()).map(|_| r.str()).collect(), r.opt_str()),
                    TAG_PROGRAMME => Rec::Programme(Programme {
                        channel: r.str(), start: r.i64(), stop: r.i64(), title: r.str(), sub_title: r.opt_str(), description: r.opt_str(),
                        categories: (0..r.u32()).map(|_| r.str()).collect(), episode: r.opt_str(), icon: r.opt_str(), live: r.u8() == 1, new: r.u8() == 1,
                    }),
                    TAG_REPORT => Rec::Report(Report { channels: r.i32(), programmes: r.i32(), outside: r.i32(), malformed: r.i32() }),
                    t => panic!("tag {t}"),
                });
            }
            if !more { return Ok(out); }
        }
    }

    fn parse(xml: &str) -> Vec<Rec> {
        parse_with(xml, Options { window: None, shift_millis: 0, language: None }).unwrap()
    }

    fn programmes(r: &[Rec]) -> Vec<&Programme> {
        r.iter().filter_map(|x| if let Rec::Programme(p) = x { Some(p) } else { None }).collect()
    }

    #[test]
    fn an_oversized_entry_is_cut_down_and_the_rest_still_parses() {
        // A damaged guide: a programme whose text runs to megabytes, and a flood of categories.
        let huge = "x".repeat(3 * 1024 * 1024);
        let cats: String = (0..500).map(|i| format!("<category>c{i}</category>")).collect();
        let xml = format!(
            "<tv><programme start=\"20261106210000 +0000\" stop=\"20261106220000 +0000\" channel=\"a\"><title>T{huge}</title><desc>\u{e9}{huge}</desc>{cats}</programme>\
             <programme start=\"20261106220000 +0000\" stop=\"20261106230000 +0000\" channel=\"a\"><title>Next</title></programme></tv>"
        );
        let r = parse(&xml);
        let p = programmes(&r);
        assert_eq!(p.len(), 2);
        assert!(p[0].title.len() <= MAX_TEXT_BYTES && p[0].title.starts_with("Txx"));
        let d = p[0].description.as_deref().unwrap();
        assert!(d.len() <= MAX_TEXT_BYTES && d.starts_with('\u{e9}'));
        assert!(p[0].categories.len() <= MAX_CATEGORIES);
        assert_eq!(p[1].title, "Next");
    }

    #[test]
    fn timezone_offsets_and_forms() {
        let utc = 1_793_998_800_000; // 2026-11-06 21:00:00 UTC (Python: datetime(2026, 11, 6, 21, tzinfo=utc).timestamp())
        assert_eq!(parse_time(Some("20261106210000 +0000")), Some(utc));
        assert_eq!(parse_time(Some("20261106210000")), Some(utc));
        assert_eq!(parse_time(Some("202611062100")), Some(utc));
        assert_eq!(parse_time(Some("20261106220000 +0100")), Some(utc));
        assert_eq!(parse_time(Some("20261106160000 -0500")), Some(utc));
        assert_eq!(parse_time(Some("20261106210000+0000")), Some(utc));
        assert_eq!(parse_time(Some("20261106233000 +0230")), Some(utc));
        assert_eq!(parse_time(Some("20261106210000 +01")), Some(utc)); // too short to be an offset: UTC, as in Kotlin
        assert_eq!(parse_time(Some("20261131210000")), None); // 31 November
        assert_eq!(parse_time(Some("20240229120000")).is_some(), true); // leap day
        assert_eq!(parse_time(Some("20230229120000")), None);
        assert_eq!(parse_time(Some("2026110621")), None); // too short
        assert_eq!(parse_time(Some("20261106210000 +ab00")), None);
        assert_eq!(parse_time(Some("20261106210000 +1900")), None); // beyond ±18 h
        assert_eq!(parse_time(None), None);
    }

    #[test]
    fn channels_programmes_and_details() {
        let r = parse(r#"<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE tv SYSTEM "xmltv.dtd">
<tv>
  <channel id=" bbc1.uk "><display-name>BBC One</display-name><display-name>BBC One</display-name><display-name>BBC 1</display-name><icon src="http://l/bbc.png"/></channel>
  <channel><display-name>No id</display-name></channel>
  <programme start="20261106210000 +0000" stop="20261106220000 +0000" channel="bbc1.uk">
    <title lang="cy">Newyddion</title><title lang="en">News &amp; Weather</title>
    <sub-title>Late</sub-title><desc><![CDATA[Headlines <live>]]> and more</desc>
    <category>News</category><category>News</category><category>Current affairs</category>
    <episode-num system="xmltv_ns">0.4.0/1</episode-num><episode-num system="onscreen">S01E05</episode-num>
    <icon src="http://i/1.png"/><live/><premiere>today</premiere>
  </programme>
  <programme start="20261106220000 +0000" channel="bbc1.uk"><title>Open ended</title></programme>
  <programme start="20261106230000 +0000" stop="20261106233000 +0000" channel="bbc1.uk"><title>Next</title></programme>
  <programme start="bad" channel="bbc1.uk"><title>X</title></programme>
  <programme start="20261106230000" stop="20261106230000" channel="x"><title>Zero length</title></programme>
  <programme start="20261106230000" stop="20261106233000" channel="x"><desc>No title</desc></programme>
</tv>"#);
        assert_eq!(r[0], Rec::Channel("bbc1.uk".into(), vec!["BBC One".into(), "BBC 1".into()], Some("http://l/bbc.png".into())));
        let ps = programmes(&r);
        assert_eq!(ps[0].title, "Newyddion"); // no preferred language: the first title
        assert_eq!(ps[0].description.as_deref(), Some("Headlines <live> and more"));
        assert_eq!(ps[0].categories, vec!["News", "Current affairs"]);
        assert_eq!(ps[0].episode.as_deref(), Some("S01E05")); // onscreen wins
        assert_eq!((ps[0].live, ps[0].new, ps[0].icon.as_deref()), (true, true, Some("http://i/1.png")));
        // The open-ended programme closes at the next one's start.
        assert_eq!(ps[1].title, "Open ended");
        assert_eq!(ps[1].stop - ps[1].start, 3_600_000);
        assert_eq!(ps[2].title, "Next");
        assert_eq!(r.last(), Some(&Rec::Report(Report { channels: 1, programmes: 3, outside: 0, malformed: 4 })));
    }

    #[test]
    fn preferred_language_window_and_shift() {
        let xml = r#"<tv>
  <programme start="20261106210000" stop="20261106220000" channel="a"><title lang="cy">Newyddion</title><title lang="EN">News</title></programme>
  <programme start="20200101000000" stop="20200101010000" channel="a"><title>Old</title></programme>
  <programme start="20261106220000" channel="b"><title>Last</title></programme>
</tv>"#;
        let from = parse_time(Some("20261106000000")).unwrap();
        let r = parse_with(xml, Options { window: Some(Window { from, to: from + 2 * 86_400_000 }), shift_millis: 30 * 60_000, language: Some("en".into()) }).unwrap();
        let ps = programmes(&r);
        assert_eq!(ps[0].title, "News");
        assert_eq!(ps[0].start, parse_time(Some("20261106213000")).unwrap()); // shifted 30 min
        assert_eq!(ps[1].title, "Last"); // open ended at the end: one hour
        assert_eq!(ps[1].stop - ps[1].start, 3_600_000);
        assert_eq!(r.last(), Some(&Rec::Report(Report { channels: 0, programmes: 2, outside: 1, malformed: 0 })));
    }

    #[test]
    fn missing_fields() {
        let r = parse(r#"<tv><channel id="c"/><programme start="20261106210000" stop="20261106220000" channel="c"><title></title></programme><programme start="20261106210000" stop="20261106220000"><title>No channel</title></programme><programme/></tv>"#);
        assert_eq!(r[0], Rec::Channel("c".into(), vec![], None));
        assert_eq!(r.last(), Some(&Rec::Report(Report { channels: 1, programmes: 0, outside: 0, malformed: 3 })));
    }

    #[test]
    fn a_guide_cut_off_mid_download_is_an_error() {
        let err = parse_with(r#"<tv><programme start="20261106210000" stop="20261106220000" channel="c"><title>A</ti"#, Options { window: None, shift_millis: 0, language: None });
        assert!(err.is_err());
        assert!(parse_with("<tv><channel id=\"a\">", Options { window: None, shift_millis: 0, language: None }).is_err());
    }

    #[test]
    fn line_ends_in_text_are_normalised_as_xml_requires() {
        let r = parse("<tv><programme start=\"20261106210000\" stop=\"20261106220000\" channel=\"c\"><title>A\r\nB\rC</title><desc><![CDATA[x\r\ny]]></desc></programme></tv>");
        let p = programmes(&r)[0];
        assert_eq!(p.title, "A\nB\nC");
        assert_eq!(p.description.as_deref(), Some("x\ny"));
    }

    #[test]
    fn xmltv_ns_format() {
        assert_eq!(format_xmltv_ns("0.4.0/1").as_deref(), Some("S1 E5"));
        assert_eq!(format_xmltv_ns(".4.").as_deref(), Some("E5"));
        assert_eq!(format_xmltv_ns("2..").as_deref(), Some("S3"));
        assert_eq!(format_xmltv_ns("x"), None);
        assert_eq!(format_xmltv_ns(".."), None);
    }
}
