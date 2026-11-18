//! Text helpers that match the Kotlin parsers exactly where it matters.

/// Kotlin's `Char.isWhitespace()`: Java whitespace (tab, line feed, vertical tab, form feed, carriage return, the
/// file/group/record/unit separators U+001C–U+001F) or a Unicode space/line/paragraph separator (Zs, Zl, Zp), which
/// includes the no-break spaces. Rust's `char::is_whitespace` differs on U+001C–U+001F and U+0085.
#[inline]
pub fn kt_ws(c: char) -> bool {
    matches!(c,
        '\u{9}'..='\u{D}' | '\u{1C}'..='\u{1F}' | ' ' | '\u{A0}' | '\u{1680}' | '\u{2000}'..='\u{200A}'
        | '\u{2028}' | '\u{2029}' | '\u{202F}' | '\u{205F}' | '\u{3000}')
}

/// Kotlin's `String.trim()`.
pub fn kt_trim(s: &str) -> &str {
    s.trim_matches(kt_ws)
}

/// ASCII case-insensitive `startsWith` (the prefixes compared are ASCII).
#[inline]
pub fn starts_ci(s: &str, prefix: &str) -> bool {
    s.len() >= prefix.len() && s.as_bytes()[..prefix.len()].eq_ignore_ascii_case(prefix.as_bytes())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn whitespace_matches_kotlin() {
        assert!(kt_ws('\u{1F}') && kt_ws('\u{A0}') && kt_ws('\u{3000}') && kt_ws('\t'));
        assert!(!kt_ws('\u{85}') && !kt_ws('\u{FEFF}') && !kt_ws('a'));
        assert_eq!(kt_trim("\u{A0} a b \u{1F}"), "a b");
    }
}
