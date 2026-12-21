(function () {
  'use strict';

  var settled = false;
  var ready = false;
  var scale = 1;
  var slideCount = 0;
  var resizeTimer = null;

  function statusEl() {
    return document.getElementById('pptx-status');
  }

  function post(name, payload) {
    try {
      var bridge = window.AndroidPptxPreview;
      if (bridge && typeof bridge[name] === 'function') {
        bridge[name](payload);
      }
    } catch (e) {
      /* bridge is absent in standalone browser validation */
    }
  }

  function friendlyError(raw) {
    var text = String(raw == null ? '' : raw).trim();
    if (!text) return 'Failed to render presentation';
    var lower = text.toLowerCase();
    if (lower.indexOf('empty') >= 0) return 'Presentation has no slides';
    if (lower.indexOf('password') >= 0 || lower.indexOf('encrypt') >= 0 || lower.indexOf('protected') >= 0) {
      return 'Presentation is password-protected or encrypted';
    }
    var http = /input:(\d+)/.exec(text);
    if (http) return 'Failed to load presentation (HTTP ' + http[1] + ')';
    if (lower.indexOf('failed to fetch') >= 0 || lower.indexOf('networkerror') >= 0 || lower.indexOf('load failed') >= 0) {
      return 'Failed to load presentation data';
    }
    if (lower.indexOf('open:') === 0) return 'Could not read presentation (' + text.slice(5) + ')';
    return text;
  }

  function showStatus(text, isError) {
    var el = statusEl();
    if (!el) return;
    el.textContent = text;
    el.className = isError ? 'pptx-status error' : 'pptx-status';
    el.style.display = 'block';
  }

  function hideStatus() {
    var el = statusEl();
    if (el) {
      el.style.display = 'none';
      el.textContent = '';
    }
  }

  function fail(raw) {
    if (settled) return;
    settled = true;
    var message = friendlyError(raw);
    showStatus(message, true);
    post('onError', message);
  }

  function succeed(sections) {
    if (settled) return;
    settled = true;
    ready = true;
    hideStatus();
    post('onReady', JSON.stringify({ ok: true, sections: sections, pages: slideCount, scale: scale }));
  }

  function availableWidth() {
    var w = document.documentElement.clientWidth || window.innerWidth || 360;
    return Math.max(120, w - 12);
  }

  function buildLabels(pages, total) {
    for (var i = 0; i < total; i++) {
      var page = pages[i];
      var label = page.previousElementSibling;
      if (!label || !label.classList || !label.classList.contains('pptx-page-label')) {
        label = document.createElement('div');
        label.className = 'pptx-page-label';
        page.parentNode.insertBefore(label, page);
      }
      label.textContent = 'Slide ' + (i + 1) + ' / ' + total;
    }
  }

  function fitToWidth() {
    var root = document.getElementById('pages');
    if (!root) return 0;
    var pages = root.querySelectorAll(':scope > .page');
    if (!pages.length) return 0;
    var avail = availableWidth();
    var i;
    for (i = 0; i < pages.length; i++) {
      pages[i].classList.add('pptx-page');
      pages[i].style.zoom = '';
    }
    var pass = [];
    for (i = 0; i < pages.length; i++) {
      var page = pages[i];
      var w = page.offsetWidth || page.getBoundingClientRect().width || parseFloat(page.style.width) || 0;
      if (w <= 0) continue;
      var s = Math.min(1, Math.max(0.05, avail / w));
      pass.push({ page: page, scale: s });
    }
    if (!pass.length) return 0;
    for (i = 0; i < pass.length; i++) {
      if (pass[i].scale < 1) pass[i].page.style.zoom = String(pass[i].scale);
    }
    scale = pass[0].scale;
    slideCount = pass.length;
    buildLabels(pages, pass.length);
    if (document.body) {
      document.body.dataset.fit = JSON.stringify({ scale: scale, pages: slideCount, avail: avail });
    }
    return scale;
  }

  function done(json) {
    if (settled) return;
    var result;
    try {
      result = typeof json === 'string' ? JSON.parse(json) : json;
    } catch (e) {
      fail('Invalid renderer result');
      return;
    }
    if (!result || typeof result !== 'object') {
      fail('Invalid renderer result');
      return;
    }
    if (!result.ok) {
      fail(result.error || 'Failed to render presentation');
      return;
    }
    var sections = Number(result.sections) || 0;
    var pages = document.querySelectorAll('#pages > .page');
    if (sections <= 0 || !pages.length) {
      fail('empty');
      return;
    }
    fitToWidth();
    succeed(sections);
  }

  window.FolioOffice = {
    done: done,
    face: function () {}
  };

  window.PptxPreviewHost = {
    fitToWidth: fitToWidth,
    state: function () {
      return { ready: ready, settled: settled, sections: slideCount, scale: scale };
    }
  };

  window.addEventListener('error', function (event) {
    if (settled) return;
    var target = event && event.target;
    if (target && target !== window && target.tagName) {
      fail('Failed to load preview resource: ' + (target.src || target.href || target.tagName));
      return;
    }
    fail((event && event.message) || 'Preview script error');
  }, true);

  window.addEventListener('unhandledrejection', function (event) {
    if (settled) return;
    var reason = event && event.reason;
    fail(reason && reason.message ? reason.message : String(reason || 'Preview error'));
  });

  window.addEventListener('resize', function () {
    if (!ready) return;
    if (resizeTimer) clearTimeout(resizeTimer);
    resizeTimer = setTimeout(function () {
      fitToWidth();
    }, 120);
  });

  document.addEventListener('click', function (e) {
    var t = e.target;
    while (t && t !== document) {
      if (t.tagName && String(t.tagName).toLowerCase() === 'a') {
        e.preventDefault();
        return;
      }
      t = t.parentNode;
    }
  }, true);

  document.addEventListener('submit', function (e) {
    e.preventDefault();
  }, true);
})();
