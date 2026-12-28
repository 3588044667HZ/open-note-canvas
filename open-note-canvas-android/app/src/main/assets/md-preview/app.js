/*
 * Offline Markdown + KaTeX preview for the Android WebView.
 * No network access, no raw HTML. Math is extracted into placeholders before markdown-it
 * parses the document so LaTeX (_ * \ etc.) is never mangled by Markdown.
 */
(function () {
  'use strict';

  var md = null;
  var rendered = false;
  var pendingScroll = null;
  var root = null;
  var bridgeTimer = null;
  var localContentVersion = 0;
  var handledScrollSerial = 0;
  var lastNotifiedError = null;
  var currentTheme = {
    bg: '#fdf8ee',
    fg: '#2a2218',
    muted: '#7a6f60',
    primary: '#8a5a2b',
    codeBg: '#efe8d4',
    divider: '#d9d0bc'
  };

  function isSpace(ch) {
    return ch === ' ' || ch === '\t' || ch === '\n' || ch === '\r' || ch === '\f' || ch === '\u00a0';
  }

  function isDigit(ch) {
    return ch >= '0' && ch <= '9';
  }

  function isEscaped(src, index) {
    var count = 0;
    var k = index - 1;
    while (k >= 0 && src.charAt(k) === '\\') {
      count++;
      k--;
    }
    return (count % 2) === 1;
  }

  function escapeHtml(text) {
    return String(text)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;');
  }

  var FENCE_OPEN_RE = /^( {0,3})(`{3,}|~{3,})/;
  var FENCE_CLOSE_RE = /^ {0,3}(`{3,}|~{3,})[ \t]*\r?$/;

  function fenceEnd(src, lineEnd, fenceChar, fenceLen) {
    var pos = lineEnd < src.length ? lineEnd + 1 : src.length;
    while (pos < src.length) {
      var le = src.indexOf('\n', pos);
      if (le === -1) le = src.length;
      var line = src.slice(pos, le);
      var m = FENCE_CLOSE_RE.exec(line);
      if (m && m[1].charAt(0) === fenceChar && m[1].length >= fenceLen) {
        return le;
      }
      pos = le < src.length ? le + 1 : src.length;
    }
    return src.length;
  }

  /**
   * Replaces math spans with alphanumeric placeholders so Markdown formatting cannot corrupt
   * the TeX source. Returns { text, items } where each item has { token, tex, display, raw }.
   */
  function extractMath(src) {
    var items = [];
    var out = [];
    var prefix = 'MDMATHXPLACEHOLDER';
    while (src.indexOf(prefix) !== -1) prefix += 'X';
    var n = src.length;
    var i = 0;
    var atLineStart = true;

    function placeholder(tex, display, raw) {
      var token = prefix + items.length + 'END';
      items.push({ token: token, tex: tex, display: display, raw: raw });
      out.push(token);
    }

    while (i < n) {
      if (atLineStart) {
        var lineEnd = src.indexOf('\n', i);
        if (lineEnd === -1) lineEnd = n;
        var line = src.slice(i, lineEnd);
        var fm = FENCE_OPEN_RE.exec(line);
        if (fm) {
          var fenceChar = fm[2].charAt(0);
          var fenceLen = fm[2].length;
          if (fenceChar !== '`' || line.indexOf('`', fm[0].length) === -1) {
            var end = fenceEnd(src, lineEnd, fenceChar, fenceLen);
            out.push(src.slice(i, end));
            i = end;
            atLineStart = false;
            continue;
          }
        }
        atLineStart = false;
      }

      var c = src.charAt(i);
      if (c === '\n') {
        out.push(c);
        i++;
        atLineStart = true;
        continue;
      }

      if (c === '`') {
        var k = 0;
        while (i + k < n && src.charAt(i + k) === '`') k++;
        var j = i + k;
        var close = -1;
        while (j < n) {
          if (src.charAt(j) === '`') {
            var r = 0;
            while (j + r < n && src.charAt(j + r) === '`') r++;
            if (r === k) {
              close = j + r;
              break;
            }
            j += r;
          } else {
            j++;
          }
        }
        if (close !== -1) {
          out.push(src.slice(i, close));
          i = close;
        } else {
          out.push(src.slice(i, i + k));
          i += k;
        }
        continue;
      }

      if (c === '\\') {
        var nx = i + 1 < n ? src.charAt(i + 1) : '';
        if (nx === '(') {
          var closeParen = src.indexOf('\\)', i + 2);
          if (closeParen > i + 1) {
            var innerParen = src.slice(i + 2, closeParen);
            if (innerParen.trim() !== '') {
              placeholder(innerParen, false, src.slice(i, closeParen + 2));
              i = closeParen + 2;
              continue;
            }
          }
          out.push('\\(');
          i += 2;
          continue;
        }
        if (nx === '[') {
          var closeBracket = src.indexOf('\\]', i + 2);
          if (closeBracket > i + 1) {
            var innerBracket = src.slice(i + 2, closeBracket);
            if (innerBracket.trim() !== '') {
              placeholder(innerBracket, true, src.slice(i, closeBracket + 2));
              i = closeBracket + 2;
              continue;
            }
          }
          out.push('\\[');
          i += 2;
          continue;
        }
        if (nx === '') {
          out.push('\\');
          i++;
          continue;
        }
        out.push(src.slice(i, i + 2));
        i += 2;
        continue;
      }

      if (c === '$') {
        if (i + 1 < n && src.charAt(i + 1) === '$') {
          var displayStart = i + 2;
          var d = displayStart;
          var dClose = -1;
          while (d < n - 1) {
            if (src.charAt(d) === '$' && src.charAt(d + 1) === '$' && !isEscaped(src, d)) {
              dClose = d;
              break;
            }
            d++;
          }
          if (dClose !== -1) {
            var displayInner = src.slice(displayStart, dClose);
            if (displayInner.trim() !== '') {
              placeholder(displayInner, true, src.slice(i, dClose + 2));
              i = dClose + 2;
              continue;
            }
          }
          out.push('$$');
          i += 2;
          continue;
        }
        var next = i + 1 < n ? src.charAt(i + 1) : '';
        if (next !== '' && !isSpace(next)) {
          var s = i + 1;
          var sClose = -1;
          while (s < n) {
            var ch = src.charAt(s);
            if (ch === '\n' || ch === '\r') break;
            if (ch === '\\') {
              s += 2;
              continue;
            }
            if (ch === '$') {
              if (s > i + 1 && !isSpace(src.charAt(s - 1))) {
                var after = s + 1 < n ? src.charAt(s + 1) : '';
                if (after === '' || !isDigit(after)) {
                  var inlineInner = src.slice(i + 1, s);
                  if (inlineInner.trim() !== '') {
                    sClose = s;
                    break;
                  }
                }
              }
            }
            s++;
          }
          if (sClose !== -1) {
            placeholder(src.slice(i + 1, sClose), false, src.slice(i, sClose + 1));
            i = sClose + 1;
            continue;
          }
        }
        out.push('$');
        i++;
        continue;
      }

      out.push(c);
      i++;
    }

    return { text: out.join(''), items: items, prefix: prefix };
  }

  function applyTheme(theme) {
    if (!theme || typeof theme !== 'object') return;
    var keys = ['bg', 'fg', 'muted', 'primary', 'codeBg', 'divider'];
    var cssVars = {
      bg: '--md-bg',
      fg: '--md-fg',
      muted: '--md-muted',
      primary: '--md-primary',
      codeBg: '--md-code-bg',
      divider: '--md-divider'
    };
    for (var i = 0; i < keys.length; i++) {
      var key = keys[i];
      var val = theme[key];
      if (typeof val === 'string' && /^#[0-9A-Fa-f]{3,8}$/.test(val)) {
        currentTheme[key] = val;
        document.documentElement.style.setProperty(cssVars[key], val);
      }
    }
    document.body.style.backgroundColor = currentTheme.bg;
  }

  function renderMathItem(item) {
    var html;
    try {
      html = window.katex.renderToString(item.tex, {
        displayMode: !!item.display,
        throwOnError: false,
        strict: 'ignore',
        trust: false,
        errorColor: '#cc3333'
      });
    } catch (e) {
      html = '<code class="md-math-error">' + escapeHtml(item.raw || item.tex) + '</code>';
    }
    var cls = item.display ? 'md-math md-math-display' : 'md-math md-math-inline';
    return '<span class="' + cls + '">' + html + '</span>';
  }

  function insideQuoteOrList(el, boundary) {
    var p = el.parentElement;
    while (p && p !== boundary) {
      var tag = p.tagName;
      if (tag === 'BLOCKQUOTE' || tag === 'LI') return true;
      p = p.parentElement;
    }
    return false;
  }

  function numberHeadings(container) {
    var headings = container.querySelectorAll('h1,h2,h3,h4,h5,h6');
    var ordinal = 0;
    for (var i = 0; i < headings.length; i++) {
      var h = headings[i];
      if (insideQuoteOrList(h, container)) continue;
      if ((h.textContent || '').trim() === '') continue;
      h.setAttribute('data-heading-index', String(ordinal));
      h.id = 'md-heading-' + ordinal;
      ordinal++;
    }
  }

  var ATTACHMENT_SRC_RE = /^(?:https?:\/\/[^\/?#@\s]+)?\/api\/attachments\/([A-Za-z0-9._-]{1,128})\/download(?:\?size=thumb)?$/i;

  /**
   * True when src looks like a server attachment image URL: absolute http(s) URL on any host or
   * root-relative `/api/attachments/<id>/download` with optional `?size=thumb` (path matched
   * case-insensitively). Same-origin validation happens in Kotlin (AttachmentCache) before the
   * WebView interception handler downloads anything.
   */
  function isAttachmentSrc(src) {
    if (typeof src !== 'string') return false;
    var s = src.trim();
    if (!s || s.length > 4096) return false;
    if (s.indexOf('#') !== -1) return false;
    var m = ATTACHMENT_SRC_RE.exec(s);
    if (!m) return false;
    var id = m[1];
    if (id === '.' || id === '..' || id.indexOf('..') !== -1) return false;
    return true;
  }

  function rewriteAttachmentSrc(src) {
    if (!isAttachmentSrc(src)) return null;
    return 'attachments?src=' + encodeURIComponent(String(src).trim());
  }

  function onAttachmentImageError(ev) {
    var img = (ev && (ev.currentTarget || ev.target)) || null;
    if (!img || !img.classList) return;
    img.classList.add('md-image-error');
  }

  /**
   * Rewrites attachment <img> sources to the same-origin local handler
   * (`attachments?src=<original>`) so the WebView never requests the remote URL directly and
   * Android can serve the locally cached file. alt/title/width/height attributes are untouched.
   */
  function rewriteAttachmentImages(container) {
    if (!container) return 0;
    var imgs = container.querySelectorAll('img');
    var count = 0;
    for (var i = 0; i < imgs.length; i++) {
      var img = imgs[i];
      var raw = img.getAttribute('src');
      var rewritten = rewriteAttachmentSrc(raw);
      if (!rewritten) continue;
      if (img.getAttribute('data-md-attachment-src') === rewritten) continue;
      img.setAttribute('data-md-original-src', String(raw).trim());
      img.setAttribute('data-md-attachment-src', rewritten);
      img.classList.remove('md-image-error');
      img.addEventListener('error', onAttachmentImageError);
      img.addEventListener('load', function (ev) {
        var el = ev && (ev.currentTarget || ev.target);
        if (el && el.classList) el.classList.remove('md-image-error');
      });
      img.setAttribute('src', rewritten);
      count++;
    }
    return count;
  }

  /**
   * Replaces math placeholders in DOM text nodes with KaTeX markup while keeping placeholders
   * inside HTML attributes (notably image alt text) as plain escaped TeX. A plain string
   * replacement on the rendered HTML would inject `<span class="...">` into `alt="..."`, break
   * the attribute and corrupt the image element.
   */
  function applyMathPlaceholders(container, ext) {
    if (!ext || !ext.items || ext.items.length === 0) return;
    var byToken = {};
    for (var i = 0; i < ext.items.length; i++) byToken[ext.items[i].token] = ext.items[i];
    var pattern = new RegExp(ext.prefix + '\\d+END', 'g');
    var plain = function (item) {
      return String(item.raw || item.tex || '');
    };

    var elements = container.querySelectorAll('*');
    for (var e = 0; e < elements.length; e++) {
      var attributes = elements[e].attributes;
      for (var a = 0; a < attributes.length; a++) {
        var attr = attributes[a];
        var value = attr.value;
        if (!value || value.indexOf(ext.prefix) === -1) continue;
        attr.value = value.replace(pattern, function (token) {
          return byToken[token] ? plain(byToken[token]) : token;
        });
      }
    }

    var walker = document.createTreeWalker(container, NodeFilter.SHOW_TEXT, null, false);
    var textNodes = [];
    while (walker.nextNode()) {
      var current = walker.currentNode;
      if (current.nodeValue && current.nodeValue.indexOf(ext.prefix) !== -1) textNodes.push(current);
    }
    for (var n = 0; n < textNodes.length; n++) {
      var node = textNodes[n];
      var text = node.nodeValue || '';
      var fragment = document.createDocumentFragment();
      var cursor = 0;
      var match;
      pattern.lastIndex = 0;
      while ((match = pattern.exec(text))) {
        if (match.index > cursor) fragment.appendChild(document.createTextNode(text.slice(cursor, match.index)));
        var item = byToken[match[0]];
        if (item) {
          var holder = document.createElement('span');
          holder.innerHTML = renderMathItem(item);
          while (holder.firstChild) fragment.appendChild(holder.firstChild);
        } else {
          fragment.appendChild(document.createTextNode(match[0]));
        }
        cursor = match.index + match[0].length;
      }
      if (cursor < text.length) fragment.appendChild(document.createTextNode(text.slice(cursor)));
      if (node.parentNode) node.parentNode.replaceChild(fragment, node);
    }
  }

  function renderContent(markdown, theme, truncated) {
    applyTheme(theme);
    var ext = extractMath(markdown || '');
    var html = md.render(ext.text);
    if (truncated) {
      html = '<div class="md-truncated">Content is large; showing the first part only</div>' + html;
    }
    root.innerHTML = html;
    applyMathPlaceholders(root, ext);
    numberHeadings(root);
    rewriteAttachmentImages(root);
    rendered = true;
  }

  function applyContent(markdown, theme, truncated) {
    var docEl = document.documentElement;
    var prevY = window.scrollY || docEl.scrollTop || 0;
    var prevH = docEl.scrollHeight || 1;
    var wasRendered = rendered;
    renderContent(String(markdown == null ? '' : markdown), theme, !!truncated);
    if (wasRendered) {
      var newH = docEl.scrollHeight || 1;
      var targetY = Math.round((prevY / prevH) * newH);
      window.scrollTo(0, Math.max(0, targetY));
    } else {
      window.scrollTo(0, 0);
    }
    if (pendingScroll !== null) {
      var pending = pendingScroll;
      pendingScroll = null;
      scrollToHeading(pending);
    }
  }

  function scrollToHeading(index) {
    var n = Number(index);
    if (!isFinite(n) || n < 0) return false;
    if (!rendered) {
      pendingScroll = Math.floor(n);
      return false;
    }
    var el = root.querySelector('[data-heading-index="' + Math.floor(n) + '"]');
    if (!el) return false;
    var docTop = window.scrollY || document.documentElement.scrollTop || 0;
    var top = el.getBoundingClientRect().top + docTop - 14;
    window.scrollTo(0, Math.max(0, Math.round(top)));
    return true;
  }

  function getBridge() {
    var bridge = window.AndroidMdPreview;
    if (!bridge || typeof bridge.getContentVersion !== 'function') return null;
    return bridge;
  }

  function notifyReady() {
    try {
      if (window.AndroidMdPreview && typeof window.AndroidMdPreview.onReady === 'function') {
        window.AndroidMdPreview.onReady();
      }
    } catch (e) {
      // Bridge unavailable (e.g. desktop browser test): ignore.
    }
  }

  function notifyError(message) {
    var text = String(message || 'Markdown preview failed');
    if (text === lastNotifiedError) return;
    lastNotifiedError = text;
    try {
      if (window.AndroidMdPreview && typeof window.AndroidMdPreview.onError === 'function') {
        window.AndroidMdPreview.onError(text);
      }
    } catch (e) {
      // ignore
    }
  }

  function notifyRendered() {
    lastNotifiedError = null;
    try {
      if (window.AndroidMdPreview && typeof window.AndroidMdPreview.onRendered === 'function') {
        window.AndroidMdPreview.onRendered();
      }
    } catch (e) {
      // ignore
    }
  }

  function syncBridge() {
    var bridge = getBridge();
    if (!bridge) return;
    if (bridgeTimer === null) {
      bridgeTimer = setInterval(syncBridge, 120);
    }
    try {
      var version = Number(bridge.getContentVersion());
      if (!isFinite(version)) version = localContentVersion;
      if (version !== localContentVersion) {
        if (typeof bridge.getContentPayload !== 'function') {
          throw new Error('Markdown preview bridge is incomplete');
        }
        var payloadRaw = bridge.getContentPayload();
        var payload = JSON.parse(String(payloadRaw == null ? '' : payloadRaw));
        if (!payload || typeof payload !== 'object') {
          throw new Error('Markdown preview payload is invalid');
        }
        var payloadVersion = Number(payload.version);
        if (!isFinite(payloadVersion)) payloadVersion = version;
        if (payloadVersion !== localContentVersion) {
          applyContent(payload.markdown, payload.theme, payload.truncated);
          localContentVersion = payloadVersion;
          notifyRendered();
        }
      }

      if (typeof bridge.getScrollPayload === 'function') {
        var scrollRaw = bridge.getScrollPayload();
        var scrollPayload = JSON.parse(String(scrollRaw == null ? '' : scrollRaw));
        var serial = Number(scrollPayload && scrollPayload.serial);
        if (isFinite(serial) && serial > handledScrollSerial) {
          var index = Number(scrollPayload && scrollPayload.index);
          if (isFinite(index) && index >= 0) {
            scrollToHeading(Math.floor(index));
          }
          handledScrollSerial = serial;
          if (typeof bridge.ackScroll === 'function') {
            try {
              bridge.ackScroll(serial);
            } catch (e) {
              // ignore acknowledgement failures
            }
          }
        }
      }
    } catch (e) {
      notifyError('Markdown preview sync failed: ' + (e && e.message ? e.message : e));
    }
  }

  function setup() {
    if (!window.markdownit || !window.katex) {
      notifyError('Markdown preview resources failed to load');
      return;
    }
    md = window.markdownit({
      html: false,
      xhtmlOut: false,
      breaks: false,
      linkify: false,
      typographer: false
    });
    md.validateLink = function (url) {
      var u = String(url || '').trim().toLowerCase();
      if (u.indexOf('http://') === 0 || u.indexOf('https://') === 0) return true;
      return /^\/api\/attachments\/[a-z0-9._-]{1,128}\/download(?:\?size=thumb)?$/.test(u);
    };

    root = document.getElementById('content');

    document.addEventListener('click', function (ev) {
      var target = ev.target;
      var anchor = null;
      while (target && target !== document) {
        if (target.tagName === 'A') {
          anchor = target;
          break;
        }
        target = target.parentElement;
      }
      if (!anchor) return;
      ev.preventDefault();
      var href = anchor.getAttribute('href') || '';
      if (/^https?:\/\//i.test(href)) {
        try {
          if (window.AndroidMdPreview && typeof window.AndroidMdPreview.openUrl === 'function') {
            window.AndroidMdPreview.openUrl(href);
          }
        } catch (e) {
          // ignore
        }
      }
    });

    window.__mdSetContent = function (markdown, theme, truncated) {
      applyContent(markdown, theme, truncated);
      notifyRendered();
    };

    window.__mdScrollToHeading = function (index) {
      return scrollToHeading(index);
    };

    window.__mdExtractMath = extractMath;
    window.__mdIsAttachmentSrc = isAttachmentSrc;
    window.__mdRewriteAttachmentSrc = rewriteAttachmentSrc;
    window.__mdRewriteAttachmentImages = rewriteAttachmentImages;

    window.__mdBridgeSync = function () {
      if (getBridge()) syncBridge();
      return localContentVersion;
    };

    notifyReady();
    if (getBridge()) syncBridge();
  }

  window.addEventListener('error', function (ev) {
    if (ev && ev.message) notifyError(ev.message);
  });

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', setup);
  } else {
    setup();
  }
})();
