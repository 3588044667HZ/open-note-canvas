(function () {
  'use strict';

  var statusEl = document.getElementById('status');
  var contentEl = document.getElementById('content');
  var stylesEl = document.getElementById('docx-styles');
  var lastScale = 0;
  var resizeTimer = null;

  function hideStatus() {
    if (statusEl) {
      statusEl.className = 'status hidden';
      statusEl.textContent = '';
    }
  }

  function showError(message) {
    if (statusEl) {
      statusEl.className = 'status error';
      statusEl.textContent = message;
    }
  }

  function post(name, payload) {
    try {
      var bridge = window.AndroidWordPreview;
      if (bridge && typeof bridge[name] === 'function') {
        var text = typeof payload === 'string' ? payload : JSON.stringify(payload);
        bridge[name](text);
      }
    } catch (e) {
      /* bridge 不存在（例如桌面浏览器独立验证）时忽略 */
    }
  }

  function errorMessage(err) {
    if (!err) return '未知错误';
    if (typeof err === 'string') return err;
    if (err.message) return String(err.message);
    return String(err);
  }

  function harden(root) {
    // 禁止脚本/内嵌对象/外部表单等主动内容
    var dangerous = root.querySelectorAll('script,iframe,object,embed,link,meta,base,form');
    for (var i = 0; i < dangerous.length; i++) dangerous[i].remove();

    // 超链接只保留文字样式，不保留 href、不响应点击
    var links = root.querySelectorAll('a');
    for (var j = 0; j < links.length; j++) {
      links[j].removeAttribute('href');
      links[j].removeAttribute('xlink:href');
      links[j].removeAttribute('target');
      links[j].addEventListener('click', function (e) {
        e.preventDefault();
      });
    }

    // 外部图片一律移除（仅允许 data:/blob: 内嵌资源）
    var imgs = root.querySelectorAll('img');
    for (var k = 0; k < imgs.length; k++) {
      var img = imgs[k];
      var src = img.getAttribute('src') || '';
      if (!/^(data:|blob:)/i.test(src)) {
        img.removeAttribute('src');
        img.style.display = 'none';
      }
      img.addEventListener('error', function () {
        this.style.visibility = 'hidden';
      });
    }

    // 移除所有内联事件处理器
    var all = root.querySelectorAll('*');
    for (var m = 0; m < all.length; m++) {
      var el = all[m];
      for (var a = el.attributes.length - 1; a >= 0; a--) {
        var attrName = el.attributes[a].name;
        if (attrName.toLowerCase().indexOf('on') === 0) {
          el.removeAttribute(attrName);
        }
      }
    }
  }

  function fitToWidth() {
    var wrapper = contentEl.querySelector('.docx-wrapper');
    if (!wrapper) return;
    var sections = contentEl.querySelectorAll('section.docx');
    if (!sections.length) return;

    wrapper.style.zoom = '';
    wrapper.style.width = '';

    var pageWidth = 0;
    for (var i = 0; i < sections.length; i++) {
      var w = sections[i].offsetWidth || parseFloat(sections[i].style.width) || 0;
      if (w > pageWidth) pageWidth = w;
    }
    if (pageWidth <= 0) return;

    var avail = document.documentElement.clientWidth || window.innerWidth || 360;
    var margin = 8;
    var scale = Math.min(1, Math.max(0.1, (avail - margin) / pageWidth));
    lastScale = scale;
    wrapper.style.width = Math.ceil(pageWidth) + 'px';
    wrapper.style.margin = '0 auto';
    if (scale < 1) {
      wrapper.style.zoom = String(scale);
    }
  }

  async function run() {
    try {
      if (!window.DocxPreview || typeof window.DocxPreview.renderAsync !== 'function') {
        throw new Error('预览组件未加载');
      }

      var response = await fetch('./document.docx', { cache: 'no-store', credentials: 'omit' });
      if (!response.ok) {
        throw new Error('无法读取文档数据（HTTP ' + response.status + '）');
      }
      var buffer = await response.arrayBuffer();
      if (!buffer || buffer.byteLength === 0) {
        throw new Error('文档内容为空');
      }

      await window.DocxPreview.renderAsync(buffer, contentEl, stylesEl, {
        className: 'docx',
        inWrapper: true,
        breakPages: true,
        ignoreLastRenderedPageBreak: false,
        renderHeaders: true,
        renderFooters: true,
        renderFootnotes: true,
        renderEndnotes: true,
        renderComments: false,
        renderChanges: false,
        useBase64URL: true,
        ignoreFonts: false,
        experimental: true
      });

      harden(contentEl);

      try {
        if (document.fonts && document.fonts.ready) await document.fonts.ready;
      } catch (e) {
        /* ignore */
      }

      fitToWidth();
      hideStatus();

      var sections = contentEl.querySelectorAll('section.docx');
      var textLength = (contentEl.textContent || '').trim().length;
      post('onReady', {
        ok: true,
        sections: sections.length,
        textLength: textLength,
        scale: lastScale
      });
    } catch (err) {
      var msg = '文档渲染失败：' + errorMessage(err);
      showError(msg);
      post('onError', msg);
    }
  }

  window.addEventListener('resize', function () {
    if (resizeTimer) clearTimeout(resizeTimer);
    resizeTimer = setTimeout(function () {
      fitToWidth();
    }, 120);
  });

  // 页面内部禁止任何导航（链接/表单/拖放）
  document.addEventListener('click', function (e) {
    var t = e.target;
    while (t && t !== document) {
      if (t.tagName === 'A') {
        e.preventDefault();
        return;
      }
      t = t.parentNode;
    }
  }, true);
  document.addEventListener('submit', function (e) {
    e.preventDefault();
  }, true);

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', run);
  } else {
    run();
  }
})();
