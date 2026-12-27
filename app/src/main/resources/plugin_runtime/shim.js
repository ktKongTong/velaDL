// Runtime shim loaded into every plugin QuickJS context before plugin code.
// It provides web-standard APIs (fetch, console, TextEncoder, ...) backed by
// the private `__vela` native bridge.
(function () {
  var native = globalThis.__vela;
  if (!native) {
    throw new Error("velaDL runtime bridge is not installed");
  }

  function arrayIterator(items) {
    var index = 0;
    var iterator = {
      next: function () {
        if (index < items.length) {
          return { value: items[index++], done: false };
        }
        return { value: undefined, done: true };
      },
      "return": function () {
        index = items.length;
        return { value: undefined, done: true };
      }
    };
    iterator[Symbol.iterator] = function () {
      return iterator;
    };
    return iterator;
  }

  function Headers(init) {
    this._map = headersToObject(init);
  }

  function headersToObject(init) {
    var out = {};
    if (init === undefined || init === null) return out;
    if (init instanceof Headers) {
      var headerKeys = Object.keys(init._map);
      for (var h = 0; h < headerKeys.length; h++) {
        out[headerKeys[h]] = init._map[headerKeys[h]];
      }
      return out;
    }
    if (Array.isArray(init)) {
      for (var i = 0; i < init.length; i++) {
        var pair = init[i];
        if (pair && pair.length >= 2) {
          out[String(pair[0]).toLowerCase()] = String(pair[1]);
        }
      }
      return out;
    }
    if (typeof init === "object") {
      var keys = Object.keys(init);
      for (var j = 0; j < keys.length; j++) {
        out[String(keys[j]).toLowerCase()] = String(init[keys[j]]);
      }
    }
    return out;
  }

  Headers.prototype.get = function (name) {
    var key = String(name).toLowerCase();
    return Object.prototype.hasOwnProperty.call(this._map, key) ? this._map[key] : null;
  };
  Headers.prototype.has = function (name) {
    return Object.prototype.hasOwnProperty.call(this._map, String(name).toLowerCase());
  };
  Headers.prototype.set = function (name, value) {
    this._map[String(name).toLowerCase()] = String(value);
  };
  Headers.prototype.append = function (name, value) {
    var key = String(name).toLowerCase();
    var text = String(value);
    if (Object.prototype.hasOwnProperty.call(this._map, key)) {
      this._map[key] = this._map[key] + ", " + text;
    } else {
      this._map[key] = text;
    }
  };
  Headers.prototype.delete = function (name) {
    delete this._map[String(name).toLowerCase()];
  };
  Headers.prototype.forEach = function (callback, thisArg) {
    var keys = Object.keys(this._map);
    for (var i = 0; i < keys.length; i++) {
      callback.call(thisArg, this._map[keys[i]], keys[i], this);
    }
  };
  Headers.prototype.entries = function () {
    var keys = Object.keys(this._map);
    var pairs = [];
    for (var i = 0; i < keys.length; i++) {
      pairs.push([keys[i], this._map[keys[i]]]);
    }
    return arrayIterator(pairs);
  };
  Headers.prototype.keys = function () {
    return arrayIterator(Object.keys(this._map));
  };
  Headers.prototype.values = function () {
    var keys = Object.keys(this._map);
    var values = [];
    for (var i = 0; i < keys.length; i++) {
      values.push(this._map[keys[i]]);
    }
    return arrayIterator(values);
  };
  Headers.prototype[Symbol.iterator] = Headers.prototype.entries;

  function Response(status, statusText, headers, body, url) {
    this.status = status;
    this.statusText = statusText || "";
    this.ok = status >= 200 && status < 300;
    this.headers = headers instanceof Headers ? headers : new Headers(headers);
    this.url = url || "";
    this.bodyUsed = false;
    this._body = body === undefined || body === null ? "" : String(body);
  }

  Response.prototype.text = function () {
    if (this.bodyUsed) {
      return Promise.reject(new TypeError("Body has already been consumed."));
    }
    this.bodyUsed = true;
    return Promise.resolve(this._body);
  };
  Response.prototype.json = function () {
    return this.text().then(function (text) {
      return JSON.parse(text);
    });
  };
  Response.prototype.clone = function () {
    if (this.bodyUsed) {
      throw new TypeError("Body has already been consumed.");
    }
    return new Response(this.status, this.statusText, this.headers, this._body, this.url);
  };

  function fetch(input, init) {
    var options = init || {};
    var url = "";
    var inheritedMethod = "GET";
    var inheritedHeaders;
    var inheritedBody;
    if (typeof input === "string") {
      url = input;
    } else if (input && typeof input.url === "string") {
      url = input.url;
      if (input.method) inheritedMethod = input.method;
      if (input.headers !== undefined) inheritedHeaders = input.headers;
      if (input.body !== undefined) inheritedBody = input.body;
    } else {
      url = String(input);
    }

    var method = String(options.method || inheritedMethod || "GET").toUpperCase();
    var headers = headersToObject(options.headers !== undefined ? options.headers : inheritedHeaders);
    var rawBody = options.body !== undefined ? options.body : inheritedBody;
    var body = rawBody === undefined || rawBody === null ? null : String(rawBody);

    var requestJson = JSON.stringify({
      url: url,
      method: method,
      headers: headers,
      body: body
    });
    return native.http(requestJson).then(function (raw) {
      var data = JSON.parse(String(raw));
      return new Response(
        Number(data.status) || 0,
        data.statusText || "",
        data.headers || {},
        data.body || "",
        url
      );
    });
  }

  function stringifyArg(value) {
    if (typeof value === "string") return value;
    try {
      var text = JSON.stringify(value);
      return text === undefined ? String(value) : text;
    } catch (_) {
      return String(value);
    }
  }

  var consoleObject = {};
  var consoleLevels = ["log", "info", "debug", "warn", "error"];
  for (var ci = 0; ci < consoleLevels.length; ci++) {
    (function (level) {
      consoleObject[level] = function () {
        var parts = [];
        for (var i = 0; i < arguments.length; i++) {
          parts.push(stringifyArg(arguments[i]));
        }
        native.log(level, parts.join(" "));
      };
    })(consoleLevels[ci]);
  }

  function utf8Encode(input) {
    var str = String(input);
    var bytes = [];
    for (var i = 0; i < str.length; i++) {
      var code = str.charCodeAt(i);
      if (code >= 0xD800 && code <= 0xDBFF) {
        if (i + 1 < str.length) {
          var low = str.charCodeAt(i + 1);
          if (low >= 0xDC00 && low <= 0xDFFF) {
            code = 0x10000 + ((code - 0xD800) << 10) + (low - 0xDC00);
            i++;
          } else {
            code = 0xFFFD;
          }
        } else {
          code = 0xFFFD;
        }
      } else if (code >= 0xDC00 && code <= 0xDFFF) {
        code = 0xFFFD;
      }
      if (code < 0x80) {
        bytes.push(code);
      } else if (code < 0x800) {
        bytes.push(0xC0 | (code >> 6), 0x80 | (code & 0x3F));
      } else if (code < 0x10000) {
        bytes.push(0xE0 | (code >> 12), 0x80 | ((code >> 6) & 0x3F), 0x80 | (code & 0x3F));
      } else {
        bytes.push(
          0xF0 | (code >> 18),
          0x80 | ((code >> 12) & 0x3F),
          0x80 | ((code >> 6) & 0x3F),
          0x80 | (code & 0x3F)
        );
      }
    }
    return new Uint8Array(bytes);
  }

  function TextEncoder() {
    this.encoding = "utf-8";
  }
  TextEncoder.prototype.encode = function (input) {
    return utf8Encode(input === undefined ? "" : input);
  };

  function TextDecoder(label) {
    this.encoding = label || "utf-8";
  }
  TextDecoder.prototype.decode = function (input) {
    if (input === undefined || input === null) return "";
    var bytes = input instanceof Uint8Array ? input : new Uint8Array(input);
    var out = "";
    var i = 0;
    while (i < bytes.length) {
      var b0 = bytes[i++];
      var code;
      if (b0 < 0x80) {
        code = b0;
      } else if (b0 >= 0xC2 && b0 <= 0xDF && i < bytes.length) {
        code = ((b0 & 0x1F) << 6) | (bytes[i++] & 0x3F);
      } else if (b0 >= 0xE0 && b0 <= 0xEF && i + 1 < bytes.length) {
        var b1 = bytes[i++];
        var b2 = bytes[i++];
        code = ((b0 & 0x0F) << 12) | ((b1 & 0x3F) << 6) | (b2 & 0x3F);
      } else if (b0 >= 0xF0 && b0 <= 0xF4 && i + 2 < bytes.length) {
        var b3 = bytes[i++];
        var b4 = bytes[i++];
        var b5 = bytes[i++];
        code = ((b0 & 0x07) << 18) | ((b3 & 0x3F) << 12) | ((b4 & 0x3F) << 6) | (b5 & 0x3F);
      } else {
        code = 0xFFFD;
      }
      if (code > 0x10FFFF || (code >= 0xD800 && code <= 0xDFFF)) {
        code = 0xFFFD;
      }
      out += String.fromCodePoint(code);
    }
    return out;
  };

  var BASE64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

  function btoa(input) {
    var str = String(input);
    var out = "";
    for (var i = 0; i < str.length; i += 3) {
      var a = str.charCodeAt(i);
      var hasB = i + 1 < str.length;
      var hasC = i + 2 < str.length;
      var b = hasB ? str.charCodeAt(i + 1) : 0;
      var c = hasC ? str.charCodeAt(i + 2) : 0;
      if (a > 255 || b > 255 || c > 255) {
        throw new Error("Invalid character");
      }
      var n = (a << 16) | (b << 8) | c;
      out += BASE64_ALPHABET.charAt((n >> 18) & 63);
      out += BASE64_ALPHABET.charAt((n >> 12) & 63);
      out += hasB ? BASE64_ALPHABET.charAt((n >> 6) & 63) : "=";
      out += hasC ? BASE64_ALPHABET.charAt(n & 63) : "=";
    }
    return out;
  }

  function atob(input) {
    var str = String(input).replace(/\s+/g, "");
    if (str.length % 4 === 1) {
      throw new Error("Invalid character");
    }
    while (str.length % 4 !== 0) {
      str += "=";
    }
    var out = "";
    for (var i = 0; i < str.length; i += 4) {
      var c1 = BASE64_ALPHABET.indexOf(str.charAt(i));
      var c2 = BASE64_ALPHABET.indexOf(str.charAt(i + 1));
      var p3 = str.charAt(i + 2);
      var p4 = str.charAt(i + 3);
      var c3 = p3 === "=" ? 0 : BASE64_ALPHABET.indexOf(p3);
      var c4 = p4 === "=" ? 0 : BASE64_ALPHABET.indexOf(p4);
      if (c1 < 0 || c2 < 0 || c3 < 0 || c4 < 0) {
        throw new Error("Invalid character");
      }
      var n = (c1 << 18) | (c2 << 12) | (c3 << 6) | c4;
      out += String.fromCharCode((n >> 16) & 255);
      if (p3 !== "=") out += String.fromCharCode((n >> 8) & 255);
      if (p4 !== "=") out += String.fromCharCode(n & 255);
    }
    return out;
  }

  function decodeParam(text) {
    var str = String(text).replace(/\+/g, " ");
    try {
      return decodeURIComponent(str);
    } catch (_) {
      return str;
    }
  }

  function encodeParam(text) {
    return encodeURIComponent(String(text))
      .replace(/[!'()~]/g, function (ch) {
        return "%" + ch.charCodeAt(0).toString(16).toUpperCase();
      })
      .replace(/%20/g, "+");
  }

  function URLSearchParams(init) {
    this._pairs = [];
    if (init === undefined || init === null) return;
    if (typeof init === "string") {
      var str = init;
      if (str.charAt(0) === "?") str = str.slice(1);
      if (str === "") return;
      var parts = str.split("&");
      for (var i = 0; i < parts.length; i++) {
        if (parts[i] === "") continue;
        var eq = parts[i].indexOf("=");
        var name = eq >= 0 ? parts[i].slice(0, eq) : parts[i];
        var value = eq >= 0 ? parts[i].slice(eq + 1) : "";
        this._pairs.push([decodeParam(name), decodeParam(value)]);
      }
      return;
    }
    if (Array.isArray(init)) {
      for (var j = 0; j < init.length; j++) {
        var pair = init[j];
        if (pair && pair.length >= 2) {
          this._pairs.push([String(pair[0]), String(pair[1])]);
        }
      }
      return;
    }
    if (typeof init === "object") {
      var keys = Object.keys(init);
      for (var k = 0; k < keys.length; k++) {
        this._pairs.push([keys[k], String(init[keys[k]])]);
      }
    }
  }

  URLSearchParams.prototype.append = function (name, value) {
    this._pairs.push([String(name), String(value)]);
  };
  URLSearchParams.prototype.delete = function (name) {
    var target = String(name);
    var next = [];
    for (var i = 0; i < this._pairs.length; i++) {
      if (this._pairs[i][0] !== target) next.push(this._pairs[i]);
    }
    this._pairs = next;
  };
  URLSearchParams.prototype.get = function (name) {
    var target = String(name);
    for (var i = 0; i < this._pairs.length; i++) {
      if (this._pairs[i][0] === target) return this._pairs[i][1];
    }
    return null;
  };
  URLSearchParams.prototype.getAll = function (name) {
    var target = String(name);
    var out = [];
    for (var i = 0; i < this._pairs.length; i++) {
      if (this._pairs[i][0] === target) out.push(this._pairs[i][1]);
    }
    return out;
  };
  URLSearchParams.prototype.has = function (name) {
    return this.get(name) !== null;
  };
  URLSearchParams.prototype.set = function (name, value) {
    var target = String(name);
    var text = String(value);
    var replaced = false;
    var next = [];
    for (var i = 0; i < this._pairs.length; i++) {
      if (this._pairs[i][0] === target) {
        if (!replaced) {
          next.push([target, text]);
          replaced = true;
        }
      } else {
        next.push(this._pairs[i]);
      }
    }
    if (!replaced) next.push([target, text]);
    this._pairs = next;
  };
  URLSearchParams.prototype.forEach = function (callback, thisArg) {
    for (var i = 0; i < this._pairs.length; i++) {
      callback.call(thisArg, this._pairs[i][1], this._pairs[i][0], this);
    }
  };
  URLSearchParams.prototype.entries = function () {
    var out = [];
    for (var i = 0; i < this._pairs.length; i++) {
      out.push([this._pairs[i][0], this._pairs[i][1]]);
    }
    return arrayIterator(out);
  };
  URLSearchParams.prototype.keys = function () {
    var out = [];
    for (var i = 0; i < this._pairs.length; i++) out.push(this._pairs[i][0]);
    return arrayIterator(out);
  };
  URLSearchParams.prototype.values = function () {
    var out = [];
    for (var i = 0; i < this._pairs.length; i++) out.push(this._pairs[i][1]);
    return arrayIterator(out);
  };
  URLSearchParams.prototype.toString = function () {
    var parts = [];
    for (var i = 0; i < this._pairs.length; i++) {
      parts.push(encodeParam(this._pairs[i][0]) + "=" + encodeParam(this._pairs[i][1]));
    }
    return parts.join("&");
  };
  URLSearchParams.prototype[Symbol.iterator] = URLSearchParams.prototype.entries;

  globalThis.Headers = Headers;
  globalThis.Response = Response;
  globalThis.fetch = fetch;
  globalThis.console = consoleObject;
  globalThis.TextEncoder = TextEncoder;
  globalThis.TextDecoder = TextDecoder;
  globalThis.URLSearchParams = URLSearchParams;
  globalThis.atob = atob;
  globalThis.btoa = btoa;

})();
