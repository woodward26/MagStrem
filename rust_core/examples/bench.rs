//! Raw parse speed on this machine, without JNI: a 100,001-line M3U (50,000 channels) and an XMLTV guide of 150,000
//! programmes (about 57 MB), in the same made-up shapes as the app's Performance check. `cargo run --release --example bench`
use magstrem_core::m3u::M3u;
use magstrem_core::wire::Wire;
use magstrem_core::xmltv::{Options, Xmltv};
use std::time::Instant;

fn main() {
    let groups = ["News", "Sports", "Movies", "Kids", "Music", "Documentary", "Entertainment", "Regional"];
    let mut m3u = String::from("#EXTM3U url-tvg=\"http://example.invalid/guide.xml\"\n");
    for i in 0..50_000 {
        m3u.push_str(&format!("#EXTINF:-1 tvg-id=\"ch{i}.example\" tvg-name=\"Channel {i}\" tvg-logo=\"http://example.invalid/logos/{i}.png\" group-title=\"{}\",Channel {i} HD\nhttp://example.invalid/live/user/pass/{i}.ts\n", groups[i % 8]));
    }
    let mut xml = String::from("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv>\n");
    let channels = 150_000 / 48;
    for c in 0..channels {
        xml.push_str(&format!("  <channel id=\"ch{c}.example\"><display-name>Channel {c}</display-name><icon src=\"http://example.invalid/logos/{c}.png\"/></channel>\n"));
    }
    for c in 0..channels {
        for p in 0..48 {
            let h = p / 2;
            let m = if p % 2 == 0 { "00" } else { "30" };
            xml.push_str(&format!("  <programme start=\"20261118{h:02}{m}00 +0000\" stop=\"20261118{h:02}{m}00 +0000\" channel=\"ch{c}.example\"><title lang=\"en\">Programme {p} on channel {c}</title><desc lang=\"en\">A made-up programme for measuring how fast this TV reads a guide. It has a description of a usual length, with a few sentences about the episode, its guests and what happens in it.</desc><category lang=\"en\">{}</category></programme>\n", groups[p % 8]));
        }
    }
    xml.push_str("</tv>\n");
    // The generator writes stop == start (malformed by the rules); stops 29 minutes later make them valid.
    let xml = fix_stops(&xml);

    for run in 0..3 {
        let t = Instant::now();
        let mut p = M3u::new(m3u.as_bytes());
        let mut w = Wire::with_capacity(256 * 1024);
        let mut bytes = 0usize;
        loop {
            w.clear();
            let more = p.next_batch(&mut w, 512).unwrap();
            bytes += w.buf.len();
            if !more { break; }
        }
        println!("run {run}: M3U {} lines, {} entries, {:.1} MB in {} ms ({} bytes of records)", 100_001, p.entries, m3u.len() as f64 / 1e6, t.elapsed().as_millis(), bytes);
        let t = Instant::now();
        let mut x = Xmltv::new(xml.as_bytes(), Options { window: None, shift_millis: 0, language: None });
        loop {
            w.clear();
            if !x.next_batch(&mut w, 512).ok().unwrap() { break; }
        }
        println!("run {run}: XMLTV {} programmes, {:.1} MB in {} ms", x.report.programmes, xml.len() as f64 / 1e6, t.elapsed().as_millis());
    }
}

fn fix_stops(xml: &str) -> String {
    let mut out = String::with_capacity(xml.len());
    for line in xml.lines() {
        if let Some(i) = line.find("stop=\"") {
            let ts = &line[i + 6..i + 20];
            let (h, m): (u32, u32) = (ts[8..10].parse().unwrap(), ts[10..12].parse().unwrap());
            let stop = format!("{}{:02}{:02}00", &ts[..8], h, m + 29);
            out.push_str(&line[..i + 6]);
            out.push_str(&stop);
            out.push_str(&line[i + 20..]);
        } else {
            out.push_str(line);
        }
        out.push('\n');
    }
    out
}
