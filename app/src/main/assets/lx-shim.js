/*
 * lx-shim.js — LX Music custom-source host environment for QuickJS.
 *
 * Evaluated by LxEngine before every source script, in a fresh runtime.
 * Host functions injected from Kotlin:
 *   __hostRequest(jsonString) -> Promise<jsonString>  (whitelisted HTTP)
 *   __hostDelay(ms)           -> Promise<void>
 *   __hostLog(string)         -> void
 *   __hostMd5(string) / __hostSha256(string) -> hex string
 *   __hostHashB64(algo, base64) -> hex string
 *   __hostCrypto(jsonString)  -> jsonString {ok, result(base64)|error}
 *   __hostResult(jsonString)  -> void (driver result capture)
 *   __lxScriptInfo            -> {name, description, version, author, homepage, rawScript}
 *
 * Driver state is exposed as globalThis.__lxState {handler, inited, updateAlert}.
 */
(function () {
  'use strict';
  var g = globalThis;

  // ---------------------------------------------------------- byte helpers
  var B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
  var B64_REV = {};
  for (var i = 0; i < B64.length; i++) B64_REV[B64[i]] = i;

  function bytesToBase64(bytes) {
    var out = '';
    for (var i = 0; i < bytes.length; i += 3) {
      var a = bytes[i];
      var b = i + 1 < bytes.length ? bytes[i + 1] : 0;
      var c = i + 2 < bytes.length ? bytes[i + 2] : 0;
      out += B64[a >> 2];
      out += B64[((a & 3) << 4) | (b >> 4)];
      out += i + 1 < bytes.length ? B64[((b & 15) << 2) | (c >> 6)] : '=';
      out += i + 2 < bytes.length ? B64[c & 63] : '=';
    }
    return out;
  }

  function base64ToBytes(str) {
    var clean = String(str).replace(/[^A-Za-z0-9+/=]/g, '');
    var out = [];
    for (var i = 0; i < clean.length; i += 4) {
      var a = B64_REV[clean[i]] || 0;
      var b = B64_REV[clean[i + 1]] || 0;
      var c = clean[i + 2] === '=' || clean[i + 2] === undefined ? -1 : (B64_REV[clean[i + 2]] || 0);
      var d = clean[i + 3] === '=' || clean[i + 3] === undefined ? -1 : (B64_REV[clean[i + 3]] || 0);
      out.push(((a << 2) | (b >> 4)) & 255);
      if (c >= 0) out.push((((b & 15) << 4) | (c >> 2)) & 255);
      if (d >= 0) out.push((((c & 3) << 6) | d) & 255);
    }
    return new LxBuffer(out);
  }

  function utf8Encode(str) {
    var out = [];
    var s = String(str);
    for (var i = 0; i < s.length; i++) {
      var cp = s.codePointAt(i);
      if (cp > 0xffff) i++;
      if (cp < 0x80) out.push(cp);
      else if (cp < 0x800) out.push(0xc0 | (cp >> 6), 0x80 | (cp & 63));
      else if (cp < 0x10000) out.push(0xe0 | (cp >> 12), 0x80 | ((cp >> 6) & 63), 0x80 | (cp & 63));
      else out.push(0xf0 | (cp >> 18), 0x80 | ((cp >> 12) & 63), 0x80 | ((cp >> 6) & 63), 0x80 | (cp & 63));
    }
    return new LxBuffer(out);
  }

  function utf8Decode(bytes) {
    var out = '';
    var i = 0;
    while (i < bytes.length) {
      var a = bytes[i];
      var cp;
      var extra;
      if (a < 0x80) { cp = a; extra = 0; }
      else if ((a & 0xe0) === 0xc0) { cp = a & 31; extra = 1; }
      else if ((a & 0xf0) === 0xe0) { cp = a & 15; extra = 2; }
      else if ((a & 0xf8) === 0xf0) { cp = a & 7; extra = 3; }
      else { cp = 0xfffd; extra = 0; }
      var ok = true;
      for (var j = 1; j <= extra; j++) {
        var b = bytes[i + j];
        if (b === undefined || (b & 0xc0) !== 0x80) { ok = false; break; }
        cp = (cp << 6) | (b & 63);
      }
      if (!ok) { out += '�'; i += 1; continue; }
      out += String.fromCodePoint(cp);
      i += extra + 1;
    }
    return out;
  }

  function bytesToHex(bytes) {
    var out = '';
    for (var i = 0; i < bytes.length; i++) {
      out += (bytes[i] < 16 ? '0' : '') + bytes[i].toString(16);
    }
    return out;
  }

  function hexToBytes(str) {
    var clean = String(str).replace(/[^0-9a-fA-F]/g, '');
    if (clean.length % 2) clean = '0' + clean;
    var out = [];
    for (var i = 0; i < clean.length; i += 2) out.push(parseInt(clean.substr(i, 2), 16));
    return new LxBuffer(out);
  }

  function binaryToBytes(str) {
    var out = new LxBuffer(String(str).length);
    for (var i = 0; i < out.length; i++) out[i] = String(str).charCodeAt(i) & 255;
    return out;
  }

  function bytesToBinary(bytes) {
    var out = '';
    for (var i = 0; i < bytes.length; i++) out += String.fromCharCode(bytes[i]);
    return out;
  }

  function normalizeEncoding(enc) {
    var e = String(enc || 'utf8').toLowerCase().replace('-', '');
    if (e === 'utf8' || e === 'utf') return 'utf8';
    if (e === 'base64' || e === 'b64') return 'base64';
    if (e === 'hex') return 'hex';
    if (e === 'binary' || e === 'latin1' || e === 'ascii') return 'binary';
    return 'utf8';
  }

  function stringToBytes(str, enc) {
    switch (normalizeEncoding(enc)) {
      case 'base64': return base64ToBytes(str);
      case 'hex': return hexToBytes(str);
      case 'binary': return binaryToBytes(str);
      default: return utf8Encode(str);
    }
  }

  function bytesToString(bytes, enc) {
    switch (normalizeEncoding(enc)) {
      case 'base64': return bytesToBase64(bytes);
      case 'hex': return bytesToHex(bytes);
      case 'binary': return bytesToBinary(bytes);
      default: return utf8Decode(bytes);
    }
  }

  function toBytes(value, enc) {
    if (value === null || value === undefined) return new LxBuffer(0);
    if (typeof value === 'string') return stringToBytes(value, enc);
    if (value instanceof Uint8Array) {
      var copy = new LxBuffer(value.length);
      copy.set(value);
      return copy;
    }
    if (value instanceof ArrayBuffer) return new LxBuffer(new Uint8Array(value));
    if (Array.isArray(value)) {
      var out = new LxBuffer(value.length);
      for (var i = 0; i < value.length; i++) out[i] = value[i] & 255;
      return out;
    }
    if (typeof value === 'number') return new LxBuffer(Math.max(0, value | 0));
    return utf8Encode(String(value));
  }

  class LxBuffer extends Uint8Array {
    toString(encoding) {
      return bytesToString(this, encoding || 'utf8');
    }
  }

  function bufferFrom(value, encoding) {
    return toBytes(value, encoding);
  }

  var bufferApi = {
    from: bufferFrom,
    bufToString: function (buf, format) {
      return bytesToString(toBytes(buf), format || 'utf8');
    },
    alloc: function (size, fill) {
      var buf = new LxBuffer(Math.max(0, size | 0));
      if (fill !== undefined) buf.fill(typeof fill === 'number' ? fill & 255 : 0);
      return buf;
    },
    concat: function (list, totalLength) {
      var parts = (list || []).map(function (item) { return toBytes(item); });
      var total = totalLength;
      if (total === undefined) {
        total = 0;
        parts.forEach(function (p) { total += p.length; });
      }
      var out = new LxBuffer(total);
      var offset = 0;
      parts.forEach(function (p) {
        var n = Math.min(p.length, total - offset);
        for (var i = 0; i < n; i++) out[offset + i] = p[i];
        offset += n;
      });
      return out;
    },
    isBuffer: function (value) { return value instanceof Uint8Array; },
    byteLength: function (str, enc) { return stringToBytes(String(str), enc).length; }
  };

  // --------------------------------------------------------------- console
  function logLine(level, args) {
    var parts = [];
    for (var i = 0; i < args.length; i++) {
      var a = args[i];
      if (typeof a === 'string') parts.push(a);
      else if (a instanceof Error) parts.push(a.stack || a.message);
      else {
        try { parts.push(JSON.stringify(a)); } catch (e) { parts.push(String(a)); }
      }
    }
    if (typeof g.__hostLog === 'function') {
      try { g.__hostLog(level + ': ' + parts.join(' ')); } catch (e) { /* ignore */ }
    }
  }
  if (typeof g.console === 'undefined') {
    g.console = {
      log: function () { logLine('log', arguments); },
      info: function () { logLine('info', arguments); },
      warn: function () { logLine('warn', arguments); },
      error: function () { logLine('error', arguments); },
      debug: function () { logLine('debug', arguments); },
      dir: function () { logLine('log', arguments); },
      table: function () { logLine('log', arguments); },
      group: function () { logLine('log', arguments); },
      groupEnd: function () {},
      time: function () {},
      timeEnd: function () {},
      assert: function (cond) { if (!cond) logLine('error', ['assertion failed']); }
    };
  }

  // ---------------------------------------------------------------- timers
  var timerSeq = 1;
  var timers = {};
  function hostDelay(ms) {
    if (typeof g.__hostDelay === 'function') return g.__hostDelay(ms);
    return Promise.resolve();
  }
  g.setTimeout = function (cb, delay) {
    var args = Array.prototype.slice.call(arguments, 2);
    var id = timerSeq++;
    var ms = Math.min(Math.max(0, Number(delay) || 0), 20000);
    var state = { cancelled: false };
    timers[id] = state;
    hostDelay(ms).then(function () {
      delete timers[id];
      if (state.cancelled) return;
      if (typeof cb === 'function') cb.apply(g, args);
    });
    return id;
  };
  g.clearTimeout = function (id) {
    if (timers[id]) { timers[id].cancelled = true; delete timers[id]; }
  };
  g.setInterval = function (cb, delay) {
    var args = Array.prototype.slice.call(arguments, 2);
    var id = timerSeq++;
    var ms = Math.min(Math.max(50, Number(delay) || 0), 20000);
    var state = { cancelled: false };
    timers[id] = state;
    var tick = function () {
      hostDelay(ms).then(function () {
        if (state.cancelled) return;
        if (typeof cb === 'function') cb.apply(g, args);
        if (!state.cancelled) tick();
      });
    };
    tick();
    return id;
  };
  g.clearInterval = g.clearTimeout;
  if (typeof g.queueMicrotask === 'undefined') {
    g.queueMicrotask = function (cb) { Promise.resolve().then(cb); };
  }

  // ------------------------------------------------------------- btoa/atob
  g.btoa = function (str) { return bytesToBase64(binaryToBytes(str)); };
  g.atob = function (str) { return bytesToBinary(base64ToBytes(str)); };

  // --------------------------------------------------- TextEncoder/Decoder
  if (typeof g.TextEncoder === 'undefined') {
    g.TextEncoder = function () {};
    g.TextEncoder.prototype.encode = function (str) { return utf8Encode(str || ''); };
  }
  if (typeof g.TextDecoder === 'undefined') {
    g.TextDecoder = function () {};
    g.TextDecoder.prototype.decode = function (bytes) {
      return bytes ? utf8Decode(toBytes(bytes)) : '';
    };
  }

  // ------------------------------------------------------- URLSearchParams
  function parseQuery(qs) {
    var pairs = [];
    var s = String(qs || '').replace(/^\?/, '');
    if (!s) return pairs;
    s.split('&').forEach(function (part) {
      if (!part) return;
      var eq = part.indexOf('=');
      var k = eq >= 0 ? part.slice(0, eq) : part;
      var v = eq >= 0 ? part.slice(eq + 1) : '';
      try { k = decodeURIComponent(k.replace(/\+/g, ' ')); } catch (e) { /* keep raw */ }
      try { v = decodeURIComponent(v.replace(/\+/g, ' ')); } catch (e) { /* keep raw */ }
      pairs.push([k, v]);
    });
    return pairs;
  }
  if (typeof g.URLSearchParams === 'undefined') {
    g.URLSearchParams = function (init) {
      this._pairs = [];
      if (typeof init === 'string') this._pairs = parseQuery(init);
      else if (Array.isArray(init)) this._pairs = init.map(function (p) { return [String(p[0]), String(p[1])]; });
      else if (init && typeof init === 'object') {
        for (var k in init) if (Object.prototype.hasOwnProperty.call(init, k)) this._pairs.push([k, String(init[k])]);
      }
    };
    g.URLSearchParams.prototype.get = function (name) {
      for (var i = 0; i < this._pairs.length; i++) if (this._pairs[i][0] === name) return this._pairs[i][1];
      return null;
    };
    g.URLSearchParams.prototype.getAll = function (name) {
      return this._pairs.filter(function (p) { return p[0] === name; }).map(function (p) { return p[1]; });
    };
    g.URLSearchParams.prototype.has = function (name) { return this.get(name) !== null; };
    g.URLSearchParams.prototype.set = function (name, value) {
      this.delete(name);
      this._pairs.push([String(name), String(value)]);
    };
    g.URLSearchParams.prototype.append = function (name, value) {
      this._pairs.push([String(name), String(value)]);
    };
    g.URLSearchParams.prototype.delete = function (name) {
      this._pairs = this._pairs.filter(function (p) { return p[0] !== name; });
    };
    g.URLSearchParams.prototype.toString = function () {
      return this._pairs.map(function (p) {
        return encodeURIComponent(p[0]) + '=' + encodeURIComponent(p[1]);
      }).join('&');
    };
    g.URLSearchParams.prototype.forEach = function (cb) {
      this._pairs.forEach(function (p) { cb(p[1], p[0]); });
    };
  }

  // ------------------------------------------------------------------- URL
  if (typeof g.URL === 'undefined') {
    g.URL = function (url, base) {
      var href = String(url);
      if (base && !/^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(href)) {
        var b = new g.URL(base);
        if (href.indexOf('//') === 0) href = b.protocol + href;
        else if (href.charAt(0) === '/') href = b.origin + href;
        else href = b.origin + b.pathname.replace(/[^/]*$/, '') + href;
      }
      var m = /^([a-zA-Z][a-zA-Z0-9+.-]*:)\/\/([^/?#]*)([^?#]*)(\?[^#]*)?(#.*)?$/.exec(href);
      if (!m) throw new Error('Invalid URL: ' + href);
      this.protocol = m[1].toLowerCase();
      var authority = m[2];
      var at = authority.lastIndexOf('@');
      if (at >= 0) authority = authority.slice(at + 1);
      var colon = authority.lastIndexOf(':');
      if (colon >= 0 && /^\d+$/.test(authority.slice(colon + 1))) {
        this.hostname = authority.slice(0, colon).toLowerCase();
        this.port = authority.slice(colon + 1);
      } else {
        this.hostname = authority.toLowerCase();
        this.port = '';
      }
      this.host = this.port ? this.hostname + ':' + this.port : this.hostname;
      this.pathname = m[3] || '/';
      this.search = m[4] || '';
      this.hash = m[5] || '';
      this.origin = this.protocol + '//' + this.host;
      this.href = this.origin + this.pathname + this.search + this.hash;
      this.searchParams = new g.URLSearchParams(this.search);
    };
    g.URL.prototype.toString = function () { return this.href; };
  }

  // ---------------------------------------------------------------- crypto
  function hashHex(algo, input) {
    if (typeof input === 'string') {
      if (algo === 'MD5' && typeof g.__hostMd5 === 'function') return g.__hostMd5(input);
      if (algo === 'SHA-256' && typeof g.__hostSha256 === 'function') return g.__hostSha256(input);
    }
    if (typeof g.__hostHashB64 === 'function') {
      return g.__hostHashB64(algo, bytesToBase64(toBytes(input)));
    }
    throw new Error('hash host function unavailable');
  }

  function hostCrypto(payload) {
    if (typeof g.__hostCrypto !== 'function') throw new Error('crypto host function unavailable');
    var res = JSON.parse(g.__hostCrypto(JSON.stringify(payload)));
    if (!res.ok) throw new Error(res.error || 'crypto failed');
    return base64ToBytes(res.result || '');
  }

  var cryptoApi = {
    md5: function (input) { return hashHex('MD5', input); },
    sha1: function (input) { return hashHex('SHA-1', input); },
    sha256: function (input) { return hashHex('SHA-256', input); },
    randomBytes: function (size) {
      var out = new LxBuffer(Math.max(0, size | 0));
      for (var i = 0; i < out.length; i++) out[i] = (Math.random() * 256) | 0;
      return out;
    },
    aesEncrypt: function (buffer, mode, key, iv) {
      return hostCrypto({
        op: 'aes',
        mode: String(mode || 'aes-128-cbc'),
        data: bytesToBase64(toBytes(buffer)),
        key: bytesToBase64(toBytes(key)),
        iv: iv === undefined || iv === null ? '' : bytesToBase64(toBytes(iv))
      });
    },
    rsaEncrypt: function (buffer, key) {
      return hostCrypto({
        op: 'rsa',
        data: bytesToBase64(toBytes(buffer)),
        key: typeof key === 'string' ? key : bytesToBase64(toBytes(key)),
        keyIsPem: typeof key === 'string'
      });
    }
  };

  // ------------------------------------------------------------ lx.request
  function formEncode(obj) {
    if (typeof obj === 'string') return obj;
    var pairs = [];
    for (var k in obj) {
      if (!Object.prototype.hasOwnProperty.call(obj, k)) continue;
      var v = obj[k];
      if (v === null || v === undefined) continue;
      if (Array.isArray(v)) {
        v.forEach(function (item) {
          pairs.push(encodeURIComponent(k) + '=' + encodeURIComponent(String(item)));
        });
      } else {
        pairs.push(encodeURIComponent(k) + '=' + encodeURIComponent(String(v)));
      }
    }
    return pairs.join('&');
  }

  function headerValue(headers, name) {
    if (!headers) return '';
    for (var k in headers) {
      if (Object.prototype.hasOwnProperty.call(headers, k) && k.toLowerCase() === name) {
        return String(headers[k]);
      }
    }
    return '';
  }

  // Builds the JSON payload understood by Kotlin __hostRequest.
  function buildHostPayload(url, options) {
    var opts = options || {};
    var headers = {};
    if (opts.headers) {
      for (var k in opts.headers) {
        if (Object.prototype.hasOwnProperty.call(opts.headers, k)) {
          headers[k] = String(opts.headers[k]);
        }
      }
    }
    var bodyText = null;
    var contentType = headerValue(headers, 'content-type');
    if (opts.body !== undefined && opts.body !== null) {
      if (typeof opts.body === 'string') bodyText = opts.body;
      else if (opts.body instanceof Uint8Array) bodyText = bytesToString(opts.body, 'binary');
      else if (contentType.indexOf('application/json') >= 0) bodyText = JSON.stringify(opts.body);
      else {
        bodyText = formEncode(opts.body);
        if (!contentType) headers['Content-Type'] = 'application/x-www-form-urlencoded';
      }
    } else if (opts.form !== undefined && opts.form !== null) {
      bodyText = formEncode(opts.form);
      if (!contentType) headers['Content-Type'] = 'application/x-www-form-urlencoded';
    } else if (opts.formData !== undefined && opts.formData !== null) {
      // LX treats formData as urlencoded too (no multipart).
      bodyText = formEncode(opts.formData);
      if (!contentType) headers['Content-Type'] = 'application/x-www-form-urlencoded';
    }
    return {
      url: String(url),
      method: String(opts.method || 'get').toUpperCase(),
      headers: headers,
      body: bodyText,
      timeout: typeof opts.timeout === 'number' ? opts.timeout : 0
    };
  }

  function lxRequest(url, options, callback) {
    if (typeof options === 'function') {
      callback = options;
      options = {};
    }
    var cancelled = false;
    var payload = buildHostPayload(url, options);
    var promise;
    if (typeof g.__hostRequest === 'function') {
      promise = g.__hostRequest(JSON.stringify(payload));
    } else {
      promise = Promise.reject(new Error('host request unavailable'));
    }
    Promise.resolve(promise).then(function (json) {
      if (cancelled || typeof callback !== 'function') return;
      var res;
      try { res = JSON.parse(json); } catch (e) { callback.call(lx, e, null, null); return; }
      if (res.error) {
        callback.call(lx, new Error(res.error), null, null);
        return;
      }
      var body = res.bodyText === undefined ? '' : res.bodyText;
      var parsed = body;
      if (typeof body === 'string' && body) {
        try { parsed = JSON.parse(body); } catch (e) { parsed = body; }
      }
      var resp = {
        statusCode: res.statusCode,
        statusMessage: res.statusMessage || '',
        headers: res.headers || {},
        body: parsed,
        raw: utf8Encode(typeof body === 'string' ? body : ''),
        bytes: typeof body === 'string' ? utf8Encode(body).length : 0
      };
      callback.call(lx, null, resp, parsed);
    }, function (err) {
      if (cancelled || typeof callback !== 'function') return;
      callback.call(lx, err instanceof Error ? err : new Error(String(err)), null, null);
    });
    return function () { cancelled = true; };
  }

  // fetch() over the same whitelisted host request (own-format sources).
  if (typeof g.fetch === 'undefined') {
    g.fetch = function (url, options) {
      var opts = options || {};
      var payload = buildHostPayload(url, {
        method: opts.method || 'get',
        headers: opts.headers || {},
        body: opts.body
      });
      if (typeof g.__hostRequest !== 'function') {
        return Promise.reject(new Error('host request unavailable'));
      }
      return g.__hostRequest(JSON.stringify(payload)).then(function (json) {
        var res = JSON.parse(json);
        if (res.error) throw new Error(res.error);
        var text = res.bodyText || '';
        var headers = res.headers || {};
        return {
          ok: res.statusCode >= 200 && res.statusCode < 300,
          status: res.statusCode,
          statusText: res.statusMessage || '',
          headers: {
            get: function (name) {
              var v = headers[String(name).toLowerCase()];
              return v === undefined ? null : v;
            }
          },
          text: function () { return Promise.resolve(text); },
          json: function () { return Promise.resolve(JSON.parse(text)); }
        };
      });
    };
  }

  // -------------------------------------------------------------------- lx
  var state = { handler: null, inited: null, updateAlert: null };
  g.__lxState = state;

  var lx = {
    EVENT_NAMES: { request: 'request', inited: 'inited', updateAlert: 'updateAlert' },
    version: '2.0.0',
    env: 'mobile',
    currentScriptInfo: g.__lxScriptInfo || {
      name: '', description: '', version: '', author: '', homepage: '', rawScript: ''
    },
    request: lxRequest,
    on: function (eventName, handler) {
      if (eventName === 'request' && typeof handler === 'function') {
        state.handler = handler;
      }
      return Promise.resolve();
    },
    send: function (eventName, data) {
      if (eventName === 'inited') state.inited = data || {};
      else if (eventName === 'updateAlert') state.updateAlert = data || {};
      return Promise.resolve();
    },
    utils: {
      buffer: bufferApi,
      crypto: cryptoApi,
      zlib: {
        inflate: function () { return Promise.reject(new Error('zlib.inflate not supported')); },
        deflate: function () { return Promise.reject(new Error('zlib.deflate not supported')); }
      }
    }
  };
  g.lx = lx;

  // ------------------------------------------------------- misc globals
  g.Buffer = bufferApi;
  if (typeof g.window === 'undefined') g.window = g;
  if (typeof g.self === 'undefined') g.self = g;
  if (typeof g.navigator === 'undefined') {
    g.navigator = { userAgent: 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36' };
  }
  if (typeof g.module === 'undefined') g.module = { exports: {} };
  if (typeof g.exports === 'undefined') g.exports = g.module.exports;
})();
