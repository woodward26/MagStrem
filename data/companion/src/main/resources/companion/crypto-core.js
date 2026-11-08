/*
 * MagStrem companion crypto (GPL-3.0). Mirrors CompanionCrypto.kt. Uses js-sha256 (global `sha256`) and
 * aes-js (global `aesjs`), because WebCrypto is unavailable on a plain-HTTP LAN page.
 */
(function (root) {
  'use strict';
  var P = BigInt('0x' +
    'FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B22514A08798E3404DD' +
    'EF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED' +
    'EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F' +
    '83655D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3B' +
    'E39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183995497CEA956AE515D2261898FA0510' +
    '15728E5A8AACAA68FFFFFFFFFFFFFFFF');
  var G = 2n;

  function randomBytes(n) {
    var b = new Uint8Array(n);
    (root.crypto || require('crypto').webcrypto).getRandomValues(b); // getRandomValues works on plain HTTP pages
    return b;
  }
  function hex(bytes) { return Array.from(bytes, function (x) { return ('0' + x.toString(16)).slice(-2); }).join(''); }
  function unhex(s) { var out = new Uint8Array(s.length / 2); for (var i = 0; i < out.length; i++) out[i] = parseInt(s.substr(i * 2, 2), 16); return out; }
  function utf8(s) { return new TextEncoder().encode(s); }
  function concat() { var len = 0, i; for (i = 0; i < arguments.length; i++) len += arguments[i].length; var out = new Uint8Array(len), o = 0; for (i = 0; i < arguments.length; i++) { out.set(arguments[i], o); o += arguments[i].length; } return out; }

  function modPow(base, exp, mod) {
    var result = 1n; base %= mod;
    while (exp > 0n) { if (exp & 1n) result = (result * base) % mod; base = (base * base) % mod; exp >>= 1n; }
    return result;
  }

  function hmac(key, data) { return new Uint8Array(root.sha256.hmac.array(key, data)); }
  function sha(data) { return new Uint8Array(root.sha256.array(data)); }

  function hkdf(ikm, salt, info, length) {
    var prk = hmac(salt, ikm), out = new Uint8Array(0), t = new Uint8Array(0), i = 1;
    while (out.length < length) { t = hmac(prk, concat(t, info, new Uint8Array([i]))); out = concat(out, t); i++; }
    return out.slice(0, length);
  }

  function aesCtr(key, iv, data) {
    return new Uint8Array(new root.aesjs.ModeOfOperation.ctr(Array.from(key), new root.aesjs.Counter(Array.from(iv))).encrypt(Array.from(data)));
  }

  function keyPair() {
    var x = BigInt('0x' + hex(randomBytes(32))) | (1n << 255n);
    return { priv: x, pub: modPow(G, x, P) };
  }

  /** DH + code (+ QR secret) → {enc, mac}; byte-identical to CompanionCrypto.deriveKeys. */
  function deriveKeys(mine, theirPubHex, code, qrSecret) {
    var B = BigInt('0x' + theirPubHex);
    if (B <= 1n || B >= P - 1n) throw new Error('Bad key from TV');
    var shared = unhex(modPow(B, mine.priv, P).toString(16).padStart(512, '0'));
    var salt = sha(utf8('magstrem-v1|' + code + '|' + (qrSecret || '')));
    var okm = hkdf(shared, salt, utf8('magstrem-companion keys|' + mine.pub.toString(16) + '|' + B.toString(16)), 64);
    return { enc: okm.slice(0, 32), mac: okm.slice(32, 64) };
  }

  function seal(keys, sid, n, text) {
    var iv = randomBytes(16), ct = aesCtr(keys.enc, iv, utf8(text));
    var mac = hmac(keys.mac, utf8(sid + '|' + n + '|' + hex(iv) + '|' + hex(ct)));
    return { sid: sid, n: n, iv: hex(iv), ct: hex(ct), mac: hex(mac) };
  }

  function open(keys, sid, e) {
    var expected = hex(hmac(keys.mac, utf8(sid + '|' + e.n + '|' + e.iv + '|' + e.ct)));
    if (expected !== e.mac) throw new Error('Reply failed verification');
    return new TextDecoder().decode(aesCtr(keys.enc, unhex(e.iv), unhex(e.ct)));
  }

  root.MagCrypto = { keyPair: keyPair, deriveKeys: deriveKeys, seal: seal, open: open, hmac: hmac, hex: hex, utf8: utf8 };
})(typeof globalThis !== 'undefined' ? globalThis : this);
