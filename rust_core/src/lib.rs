//! MagStrem AI native core: streaming M3U and XMLTV parsers ([`m3u`], [`xmltv`]) and their JNI entry points
//! ([`jni_api`]). Parsing only: playback stays with Media3/ExoPlayer in Kotlin.
pub mod jni_api;
pub mod m3u;
pub mod text;
pub mod wire;
pub mod xmltv;
