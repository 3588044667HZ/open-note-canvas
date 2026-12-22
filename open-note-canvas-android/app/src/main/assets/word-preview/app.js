(function () {
  'use strict';

  var statusEl = document.getElementById('status');
  var contentEl = document.getElementById('content');
  var stylesEl = document.getElementById('docx-styles');
  var lastScale = 1;
  var resizeTimer = null;
  var lazyMode = false;
  var lazyScrollScheduled = false;
  var lazyObserver = null;
  var outlineTimer = null;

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
      /* bridge 不存在时（浏览器手动验证）直接忽略 */
    }
  }

  function errorMessage(err) {
    if (!err) return '未知错误';
    if (typeof err === 'string') return err;
    if (err.message) return String(err.message);
    return String(err);
  }

  function harden(root) {
    // 禁止脚本/内嵌对象/外部资源加载
    var dangerous = root.querySelectorAll('script,iframe,object,embed,link,meta,base,form');
    for (var i = 0; i < dangerous.length; i++) dangerous[i].remove();

    // 保留纯展示样式，移除所有可点击跳转
    var links = root.querySelectorAll('a');
    for (var j = 0; j < links.length; j++) {
      links[j].removeAttribute('href');
      links[j].removeAttribute('xlink:href');
      links[j].removeAttribute('target');
      links[j].addEventListener('click', function (e) {
        e.preventDefault();
      });
    }

    // 外部图片一律移除，只允许 data:/blob: 内嵌资源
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

    // 移除内联事件处理器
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

  function cssLengthToPx(value) {
    if (!value) return 0;
    var m = /^\s*(-?\d*\.?\d+)\s*(pt|px|in|cm|mm)?\s*$/i.exec(String(value));
    if (!m) return 0;
    var n = parseFloat(m[1]);
    if (!isFinite(n)) return 0;
    switch ((m[2] || 'px').toLowerCase()) {
      case 'pt': return n * 96 / 72;
      case 'in': return n * 96;
      case 'cm': return n * 96 / 2.54;
      case 'mm': return n * 96 / 25.4;
      default: return n;
    }
  }

  // Word 列表常把 Symbol/Wingdings 的私有区字符（如 U+F0B7 圆点、U+F0A7 方块）
  // 写进 numbering.xml；Android WebView 没有这些旧字体，会显示成方框。这里统一映射为标准 Unicode。
  var LEGACY_BULLET_MAP = {
    '\uF0B7': '\u2022', // Symbol: bullet
    '\uF0A7': '\u25AA', // Wingdings: small black square
    '\uF06E': '\u25A0', // Wingdings: black square
    '\uF06C': '\u25CF', // Wingdings: black circle
    '\uF0A1': '\u25CB', // Wingdings: white circle
    '\uF0A8': '\u25A1', // Wingdings: white square
    '\uF0FC': '\u2713', // Wingdings: check mark
    '\uF0FB': '\u2717', // Wingdings: ballot X
    '\uF0D8': '\u25B6', // Wingdings: arrowhead
    '\uF0E8': '\u27A4', // Wingdings: arrow
    '\uF076': '\u25C6'  // Wingdings: diamond
  };
  var LEGACY_SYMBOL_FONT_RE = /(^|[\s,])["']?(symbol|wingdings(\s*[23])?|webdings|marlett|bookshelf symbol 7|mt extra)["']?([\s,]|$)/i;
  var SAFE_BULLET_FONT = '"Noto Sans Symbols 2", "Noto Sans Symbols", "Segoe UI Symbol", "DejaVu Sans", Arial, sans-serif';

  function mapPrivateUseGlyphs(text) {
    var out = '';
    var changed = false;
    for (var i = 0; i < text.length; i++) {
      var code = text.charCodeAt(i);
      if (code >= 0xE000 && code <= 0xF8FF) {
        var ch = text.charAt(i);
        out += LEGACY_BULLET_MAP[ch] || '\u2022';
        changed = true;
      } else {
        out += text.charAt(i);
      }
    }
    return { text: out, changed: changed };
  }

  function fixPrivateUsePseudoContent(root) {
    if (!root) return;
    var styleEls = root.querySelectorAll('style');
    for (var s = 0; s < styleEls.length; s++) {
      var sheet = styleEls[s].sheet;
      if (!sheet || !sheet.cssRules) continue;
      fixRuleList(sheet.cssRules);
    }
  }

  function fixRuleList(rules) {
    for (var i = 0; i < rules.length; i++) {
      var rule = rules[i];
      if (!rule) continue;
      if (rule.cssRules && !rule.selectorText) {
        fixRuleList(rule.cssRules);
        continue;
      }
      if (!rule.selectorText || !rule.style) continue;
      if (!/(::?before|::?after|::?marker)\b/i.test(rule.selectorText)) continue;
      var content = rule.style.content;
      if (!content || content === 'none' || content === 'normal') continue;
      var mapped = mapPrivateUseGlyphs(content);
      if (!mapped.changed) continue;
      if (mapped.text !== content) {
        rule.style.setProperty('content', mapped.text);
      }
      if (LEGACY_SYMBOL_FONT_RE.test(rule.style.fontFamily || '')) {
        rule.style.setProperty('font-family', SAFE_BULLET_FONT, 'important');
      }
    }
  }

  function rememberColumnWidths(cols) {
    for (var i = 0; i < cols.length; i++) {
      var col = cols[i];
      if (!col.dataset.docxOrigWidth) {
        var w = cssLengthToPx(col.style.width || col.getAttribute('width'));
        if (w > 0) col.dataset.docxOrigWidth = String(w);
      }
    }
  }

  function fitImages(section, contentWidth) {
    var imgs = section.querySelectorAll('img');
    for (var i = 0; i < imgs.length; i++) {
      var img = imgs[i];
      if (img.style.display === 'none' || img.style.visibility === 'hidden') continue;
      var holder = img.parentElement;
      var box = null;
      if (holder && holder !== section && holder.tagName === 'DIV' &&
          holder.style && holder.style.position === 'relative' &&
          String(holder.style.display || '').indexOf('inline-block') >= 0) {
        box = holder;
      }
      if (box) {
        if (!box.dataset.docxOrigW) {
          var ow = cssLengthToPx(box.style.width) || box.offsetWidth || 0;
          var oh = cssLengthToPx(box.style.height) || box.offsetHeight || 0;
          if (ow <= 0) continue;
          box.dataset.docxOrigW = String(ow);
          box.dataset.docxOrigH = String(oh);
          var iw = cssLengthToPx(img.style.width) || img.offsetWidth || ow;
          var ih = cssLengthToPx(img.style.height) || img.offsetHeight || oh;
          img.dataset.docxOrigW = String(iw);
          img.dataset.docxOrigH = String(ih);
          img.dataset.docxOrigLeft = img.style.left || '';
          img.dataset.docxOrigTop = img.style.top || '';
        }
        var bw = parseFloat(box.dataset.docxOrigW) || 0;
        if (bw <= 0) continue;
        var fit = Math.min(1, contentWidth / bw);
        var bh = parseFloat(box.dataset.docxOrigH) || 0;
        box.style.width = (bw * fit) + 'px';
        if (bh > 0) box.style.height = (bh * fit) + 'px';
        var iw0 = parseFloat(img.dataset.docxOrigW) || 0;
        var ih0 = parseFloat(img.dataset.docxOrigH) || 0;
        if (iw0 > 0) img.style.width = (iw0 * fit) + 'px';
        if (ih0 > 0) img.style.height = (ih0 * fit) + 'px';
        var l0 = cssLengthToPx(img.dataset.docxOrigLeft);
        var t0 = cssLengthToPx(img.dataset.docxOrigTop);
        if (l0) img.style.left = (l0 * fit) + 'px';
        if (t0) img.style.top = (t0 * fit) + 'px';
      } else {
        // 非 docx-preview 固定尺寸容器的图片交给 CSS 自适应
        img.style.removeProperty('width');
        img.style.removeProperty('height');
      }
    }
  }

  function layoutTables(section, contentWidth) {
    var tables = section.querySelectorAll('table');
    for (var i = 0; i < tables.length; i++) {
      var table = tables[i];
      if (table.parentElement && table.parentElement.closest && table.parentElement.closest('table')) {
        continue;
      }
      var cols = table.querySelectorAll('colgroup > col');
      rememberColumnWidths(cols);
      var natural = 0;
      for (var c = 0; c < cols.length; c++) {
        natural += parseFloat(cols[c].dataset.docxOrigWidth || '0') || 0;
      }
      var firstRow = table.rows && table.rows.length ? table.rows[0] : null;
      var ncols = cols.length || (firstRow ? firstRow.cells.length : 0);

      if (!(natural > 0)) {
        // 没有列宽信息时让浏览器自适应，限制在卡片宽度内
        table.style.setProperty('width', '100%', 'important');
        table.style.setProperty('max-width', '100%', 'important');
        table.style.removeProperty('min-width');
        table.style.removeProperty('table-layout');
        continue;
      }

      var mode;
      if (natural <= contentWidth * 1.02) {
        mode = 'natural';
      } else if (ncols > 0 && ncols <= 4 && natural <= contentWidth * 1.75) {
        mode = 'fit';
      } else {
        mode = 'scroll';
      }

      var currentWrap = table.parentElement;
      var wrapped = !!(currentWrap && currentWrap.classList && currentWrap.classList.contains('docx-table-scroll'));

      if (mode === 'scroll') {
        if (!wrapped) {
          var wrap = document.createElement('div');
          wrap.className = 'docx-table-scroll';
          wrap.addEventListener('scroll', function () {
            updateScrollCue(this);
          }, { passive: true });
          table.parentNode.insertBefore(wrap, table);
          wrap.appendChild(table);
        }
        var naturalWidth = Math.ceil(natural);
        table.style.setProperty('width', naturalWidth + 'px', 'important');
        table.style.setProperty('min-width', naturalWidth + 'px', 'important');
        table.style.setProperty('max-width', 'none', 'important');
        table.style.setProperty('table-layout', 'fixed', 'important');
        for (var s = 0; s < cols.length; s++) {
          var sw = parseFloat(cols[s].dataset.docxOrigWidth) || 0;
          if (sw > 0) cols[s].style.setProperty('width', sw + 'px', 'important');
        }
        updateScrollCue(table.parentElement);
      } else {
        if (wrapped) {
          currentWrap.parentNode.insertBefore(table, currentWrap);
          currentWrap.parentNode.removeChild(currentWrap);
        }
        if (mode === 'natural') {
          table.style.setProperty('width', Math.ceil(natural) + 'px', 'important');
          table.style.setProperty('max-width', '100%', 'important');
          for (var n = 0; n < cols.length; n++) {
            var nw = parseFloat(cols[n].dataset.docxOrigWidth) || 0;
            if (nw > 0) cols[n].style.setProperty('width', nw + 'px', 'important');
          }
        } else {
          table.style.setProperty('width', '100%', 'important');
          table.style.setProperty('max-width', '100%', 'important');
          for (var f = 0; f < cols.length; f++) {
            var fw = parseFloat(cols[f].dataset.docxOrigWidth) || 0;
            var pct = natural > 0 ? (fw * 100 / natural) : (100 / Math.max(1, cols.length));
            cols[f].style.setProperty('width', pct.toFixed(4) + '%', 'important');
          }
        }
        table.style.setProperty('min-width', '0', 'important');
        table.style.setProperty('table-layout', 'fixed', 'important');
      }
    }
  }

  // TOC 的制表位前导符用 word-spacing 撑开，在窄屏会超出卡片；按需压缩间距让整行收回卡片内。
  function fitTabStops(section, zoom) {
    var allTabs = section.querySelectorAll('.docx-tab-stop');
    if (!allTabs.length) return;
    var paras = [];
    for (var i = 0; i < allTabs.length; i++) {
      var tab = allTabs[i];
      if (!tab.dataset.docxOrigWs) {
        tab.dataset.docxOrigWs = tab.style.wordSpacing || '';
      }
      tab.style.wordSpacing = tab.dataset.docxOrigWs;
      var p = tab.closest ? tab.closest('p') : null;
      if (!p) p = tab.parentElement;
      if (p && paras.indexOf(p) < 0) paras.push(p);
    }
    var z = zoom > 0 ? zoom : 1;
    for (var pi = 0; pi < paras.length; pi++) {
      var para = paras[pi];
      var pRect = para.getBoundingClientRect();
      if (pRect.width <= 0) continue;
      var limit = pRect.right + 0.5;
      var maxRight = 0;
      var desc = para.querySelectorAll('*');
      for (var d = 0; d < desc.length; d++) {
        var r = desc[d].getBoundingClientRect();
        if (r.width > 0 && r.right > maxRight) maxRight = r.right;
      }
      var overflow = maxRight - limit;
      if (overflow <= 1) continue;
      var ptabs = para.querySelectorAll('.docx-tab-stop');
      overflow = overflow / z;
      for (var t = ptabs.length - 1; t >= 0 && overflow > 0.5; t--) {
        var tb = ptabs[t];
        var wsPx = cssLengthToPx(tb.style.wordSpacing || '0px');
        if (wsPx <= 0) continue;
        var cut = Math.min(wsPx, overflow);
        tb.style.wordSpacing = (wsPx - cut) + 'px';
        overflow -= cut;
      }
    }
  }

  // 目录行：把“标题 + 制表位前导符 + 页码”改成弹性布局，窄屏自动换行而不溢出卡片。
  function flexifyTocLines(section) {
    var tabs = section.querySelectorAll('.docx-tab-stop');
    if (!tabs.length) return;
    var paras = [];
    for (var i = 0; i < tabs.length; i++) {
      var p = tabs[i].closest ? tabs[i].closest('p') : null;
      if (!p || !/toc/i.test(String(p.className || ''))) continue;
      if (paras.indexOf(p) < 0) paras.push(p);
    }
    for (var pi = 0; pi < paras.length; pi++) {
      var para = paras[pi];
      if (para.dataset.docxTocFlex) continue;
      var ptabs = para.querySelectorAll('.docx-tab-stop');
      if (ptabs.length !== 1) continue;
      var a = para.firstElementChild;
      if (!a || a.tagName !== 'A' || para.children.length !== 1) continue;
      var leaderHost = ptabs[0].parentElement;
      while (leaderHost && leaderHost.parentElement !== a) leaderHost = leaderHost.parentElement;
      if (!leaderHost || leaderHost.parentElement !== a) continue;
      if ((leaderHost.textContent || '').replace(/\u00a0/g, '').trim() !== '') continue;
      var nodes = Array.prototype.slice.call(a.childNodes);
      var idx = nodes.indexOf(leaderHost);
      if (idx < 0) continue;
      var title = document.createElement('span');
      title.className = 'docx-toc-title';
      var leader = document.createElement('span');
      leader.className = 'docx-toc-leader';
      var page = document.createElement('span');
      page.className = 'docx-toc-page';
      for (var b = 0; b < idx; b++) title.appendChild(nodes[b]);
      for (var af = idx + 1; af < nodes.length; af++) page.appendChild(nodes[af]);
      if (leaderHost.parentNode) leaderHost.parentNode.removeChild(leaderHost);
      a.appendChild(title);
      a.appendChild(leader);
      a.appendChild(page);
      a.classList.add('docx-toc-line');
      para.dataset.docxTocFlex = '1';
    }
  }

  function updateScrollCue(wrap) {
    if (!wrap || !wrap.classList || !wrap.classList.contains('docx-table-scroll')) return;
    var max = wrap.scrollWidth - wrap.clientWidth;
    if (max <= 1 || wrap.scrollLeft >= max - 2) {
      wrap.classList.add('at-end');
    } else {
      wrap.classList.remove('at-end');
    }
  }

  // ---------- 大纲（标题 -> Kotlin 抽屉） ----------

  var OUTLINE_MAX_ENTRIES = 500;
  var OUTLINE_MAX_TITLE = 300;
  var OUTLINE_ID_RE = /^docx-outline-[A-Za-z0-9_-]{1,64}$/;
  var OUTLINE_CANDIDATE_SELECTOR = 'h1,h2,h3,h4,h5,h6,[class*="docx_heading"],[class*="docx_title"]';
  var OUTLINE_SKIP_ANCESTOR_SELECTOR = '.docx_tocheading,.docx-toc-line,[class*="docx_toc"],table,header,footer';

  function safeOutlineId(id) {
    return typeof id === 'string' && OUTLINE_ID_RE.test(id);
  }

  function outlineLevel(el) {
    var tag = String((el && el.tagName) || '').toLowerCase();
    var hm = /^h([1-6])$/.exec(tag);
    if (hm) return parseInt(hm[1], 10);
    var cls = String((el && el.className) || '');
    // 目录标题/目录条目不算大纲
    if (/(^|\s)docx[_-]?toc/i.test(cls)) return 0;
    if (/(^|[\s_-])toc([\s_-]|$)/i.test(cls)) return 0;
    var cm = /(?:^|\s)docx_heading[-_]?([1-6])(?=\s|$)/i.exec(cls);
    if (cm) return parseInt(cm[1], 10);
    if (/(?:^|\s)docx_title(?=\s|$)/i.test(cls)) return 1;
    return 0;
  }

  function outlineTitle(el) {
    var title = String(el.textContent || '').replace(/\s+/g, ' ').trim();
    if (title.length > OUTLINE_MAX_TITLE) title = title.substring(0, OUTLINE_MAX_TITLE);
    return title;
  }

  function assignOutlineId(el, index) {
    var id = 'docx-outline-' + index;
    var suffix = 0;
    var existing = document.getElementById(id);
    while (existing && existing !== el) {
      suffix++;
      id = 'docx-outline-' + index + '-' + suffix;
      existing = document.getElementById(id);
    }
    el.id = id;
    return id;
  }

  function collectSemanticOutline() {
    var items = [];
    if (!contentEl) return items;
    var candidates = contentEl.querySelectorAll(OUTLINE_CANDIDATE_SELECTOR);
    var seen = [];
    for (var i = 0; i < candidates.length && items.length < OUTLINE_MAX_ENTRIES; i++) {
      var el = candidates[i];
      if (!el || seen.indexOf(el) >= 0) continue;
      seen.push(el);
      if (el.closest && el.closest(OUTLINE_SKIP_ANCESTOR_SELECTOR)) continue;
      var level = outlineLevel(el);
      if (level < 1 || level > 6) continue;
      var title = outlineTitle(el);
      if (!title) continue;
      items.push({ id: assignOutlineId(el, items.length), level: level, title: title });
    }
    return items;
  }

  // Word 很多文档的标题样式 ID 是数字/任意字符串（如 docx_21 表示标题 2），
  // docx-preview 不会输出 docx_headingN 类名；按类统计排版特征推断标题层级。
  function visualTypo(el, win) {
    var spans = el.querySelectorAll('span');
    var leaves = [];
    for (var i = 0; i < spans.length; i++) {
      if (!spans[i].querySelector('span')) leaves.push(spans[i]);
    }
    var nodes = leaves.length ? leaves : [el];
    var maxFs = 0;
    var firstColor = null;
    var totalChars = 0;
    var boldChars = 0;
    var fontSizeChars = {};
    var colorChars = {};
    for (var j = 0; j < nodes.length; j++) {
      var text = String(nodes[j].textContent || '').replace(/\s+/g, '');
      if (!text) continue;
      var cs = win.getComputedStyle(nodes[j]);
      var fs = parseFloat(cs.fontSize) || 0;
      if (fs > maxFs) maxFs = fs;
      var fw = cs.fontWeight === 'bold' ? 700 : (parseInt(cs.fontWeight, 10) || 400);
      var color = cs.color || '';
      var len = text.length;
      totalChars += len;
      if (fw >= 600) boldChars += len;
      if (firstColor === null) firstColor = color;
      var fk = fs.toFixed(1);
      fontSizeChars[fk] = (fontSizeChars[fk] || 0) + len;
      if (color) colorChars[color] = (colorChars[color] || 0) + len;
    }
    var maxKey = null, maxVal = -1;
    for (var k in fontSizeChars) {
      if (Object.prototype.hasOwnProperty.call(fontSizeChars, k) && fontSizeChars[k] > maxVal) {
        maxVal = fontSizeChars[k];
        maxKey = k;
      }
    }
    var colorKey = null;
    maxVal = -1;
    for (var c in colorChars) {
      if (Object.prototype.hasOwnProperty.call(colorChars, c) && colorChars[c] > maxVal) {
        maxVal = colorChars[c];
        colorKey = c;
      }
    }
    return {
      maxFs: maxFs || (maxKey ? parseFloat(maxKey) : 0),
      bodyFs: maxKey ? parseFloat(maxKey) : 0,
      boldRatio: totalChars > 0 ? boldChars / totalChars : 0,
      color: firstColor || '',
      dominantColor: colorKey || firstColor || '',
      chars: totalChars
    };
  }

  function collectVisualOutline() {
    var items = [];
    if (!contentEl) return items;
    var win = window;
    var all = contentEl.querySelectorAll('article p');
    var paras = [];
    var fsWeights = {};
    var bodyColorWeights = {};
    for (var i = 0; i < all.length; i++) {
      var p = all[i];
      if (p.closest && p.closest(OUTLINE_SKIP_ANCESTOR_SELECTOR)) continue;
      var title = outlineTitle(p);
      if (!title) continue;
      var cls = String(p.className || '');
      if (/(?:^|\s|_)toc/i.test(cls)) continue;
      var typo = visualTypo(p, win);
      if (typo.bodyFs > 0) {
        var bk = typo.bodyFs.toFixed(1);
        fsWeights[bk] = (fsWeights[bk] || 0) + typo.chars + 1;
      }
      paras.push({ el: p, cls: cls || ('tag:' + p.tagName), title: title, typo: typo });
    }
    if (!paras.length) return items;
    var bodyFs = 16, best = -1;
    for (var fk in fsWeights) {
      if (Object.prototype.hasOwnProperty.call(fsWeights, fk) && fsWeights[fk] > best) {
        best = fsWeights[fk];
        bodyFs = parseFloat(fk);
      }
    }
    for (var pi = 0; pi < paras.length; pi++) {
      if (paras[pi].typo.boldRatio < 0.5) {
        var col = paras[pi].typo.dominantColor || paras[pi].typo.color;
        if (col) {
          var w = paras[pi].typo.chars + 1;
          bodyColorWeights[col] = (bodyColorWeights[col] || 0) + w;
        }
      }
    }
    var bodyColor = '', cbest = -1;
    for (var colKey in bodyColorWeights) {
      if (Object.prototype.hasOwnProperty.call(bodyColorWeights, colKey) && bodyColorWeights[colKey] > cbest) {
        cbest = bodyColorWeights[colKey];
        bodyColor = colKey;
      }
    }
    var stats = {};
    for (var j = 0; j < paras.length; j++) {
      var info = paras[j];
      if (info.title.length > 120) continue;
      var st = stats[info.cls];
      if (!st) {
        st = { count: 0, sizeSum: 0, boldCount: 0, colorCount: 0, lenSum: 0 };
        stats[info.cls] = st;
      }
      st.count++;
      st.sizeSum += info.typo.maxFs;
      if (info.typo.boldRatio >= 0.75) st.boldCount++;
      var pc = info.typo.dominantColor || info.typo.color;
      if (bodyColor && pc && pc !== bodyColor) st.colorCount++;
      st.lenSum += info.title.length;
    }
    var candidates = [];
    for (var ck in stats) {
      if (!Object.prototype.hasOwnProperty.call(stats, ck)) continue;
      var s = stats[ck];
      var avgSize = s.sizeSum / s.count;
      var boldRatio = s.boldCount / s.count;
      var colorRatio = s.colorCount / s.count;
      var avgLen = s.lenSum / s.count;
      var isLarge = avgSize >= bodyFs * 1.12;
      var isBold = boldRatio >= 0.6 && avgSize >= bodyFs * 0.85;
      var isColored = colorRatio >= 0.75 && avgSize >= bodyFs * 0.85 && avgLen <= 60 && s.count >= 2;
      var isListCls = /docx-num-/i.test(ck);
      if (avgLen > 80) continue;
      if (isListCls && !isLarge && !isBold) continue;
      if (!(isLarge || isBold || isColored)) continue;
      // 列表编号/普通正文的大段强调不作为标题
      if (!isLarge && !isBold && !isColored) continue;
      candidates.push({ cls: ck, avgSize: avgSize });
    }
    if (!candidates.length) return items;
    candidates.sort(function (a, b) { return b.avgSize - a.avgSize; });
    var levelBySize = {};
    var levelByClass = {};
    var distinct = 0;
    var lastSize = -1;
    for (var ci = 0; ci < candidates.length; ci++) {
      var key = candidates[ci].avgSize.toFixed(1);
      if (Math.abs(candidates[ci].avgSize - lastSize) > 0.25) {
        distinct++;
        lastSize = candidates[ci].avgSize;
      }
      levelBySize[key] = Math.min(6, distinct);
    }
    for (var cj = 0; cj < candidates.length; cj++) {
      var ckey = candidates[cj].avgSize.toFixed(1);
      levelByClass[candidates[cj].cls] = levelBySize[ckey] || 1;
    }
    var seenTitles = {};
    for (var k = 0; k < paras.length && items.length < OUTLINE_MAX_ENTRIES; k++) {
      var pinfo = paras[k];
      var lvl = levelByClass[pinfo.cls];
      if (!lvl) continue;
      // 跳过封面/目录等重复文本（同标题连续出现只保留一次）
      var dedupeKey = lvl + '|' + pinfo.title;
      if (seenTitles[dedupeKey]) continue;
      seenTitles[dedupeKey] = true;
      items.push({ id: assignOutlineId(pinfo.el, items.length), level: lvl, title: pinfo.title });
    }
    return items;
  }

  function collectOutline() {
    try {
      if (!contentEl) return [];
      var semantic = collectSemanticOutline();
      if (semantic.length > 0) return semantic;
      return collectVisualOutline();
    } catch (e) {
      return [];
    }
  }

  window.__docxOutlineScrollTo = function (id) {
    try {
      if (!safeOutlineId(id)) return false;
      var el = document.getElementById(id);
      if (!el) return false;
      try {
        el.style.scrollMarginTop = '12px';
      } catch (e1) {}
      // 目标位于惰性分块内时先准备好该分块的表格/图片/制表位，避免跳转后高度变化
      try {
        var chunk = el.closest ? el.closest('.docx-lazy-chunk') : null;
        if (chunk) {
          var sec = chunk.closest ? chunk.closest('section.docx') : null;
          prepareChunk(chunk, sectionContentWidth(sec, 320), lastScale);
        }
      } catch (ePrep) {}
      try {
        el.scrollIntoView({ behavior: 'auto', block: 'start' });
      } catch (e2) {
        el.scrollIntoView(true);
      }
      try {
        setTimeout(function () {
          try {
            var r = el.getBoundingClientRect();
            if (Math.abs(r.top - 12) > 8) el.scrollIntoView({ behavior: 'auto', block: 'start' });
          } catch (eR) {}
        }, 80);
      } catch (e3) {}
      try {
        el.style.backgroundColor = 'rgba(255, 213, 79, 0.35)';
        setTimeout(function () {
          try {
            el.style.backgroundColor = '';
          } catch (e3) {}
        }, 1500);
      } catch (e4) {}
      return true;
    } catch (e) {
      return false;
    }
  };

  // ---------- 长文档惰性渲染 ----------

  var LAZY_BLOCK_THRESHOLD = 48;
  var LAZY_CHUNK_BLOCKS = 12;
  var LAZY_MARGIN_PX = 900;

  function buildLazyChunks() {
    if (!contentEl) return 0;
    var sections = contentEl.querySelectorAll('section.docx');
    var total = 0;
    for (var s = 0; s < sections.length; s++) {
      var a = sections[s].querySelector('article');
      if (a) total += a.children.length;
    }
    if (total < LAZY_BLOCK_THRESHOLD) return 0;
    var chunks = 0;
    for (var si = 0; si < sections.length; si++) {
      var article = sections[si].querySelector('article');
      if (!article || article.children.length === 0) continue;
      var children = Array.prototype.slice.call(article.children);
      for (var i = 0; i < children.length; i += LAZY_CHUNK_BLOCKS) {
        var group = children.slice(i, i + LAZY_CHUNK_BLOCKS);
        var chunk = document.createElement('div');
        chunk.className = 'docx-lazy-chunk';
        chunk.style.containIntrinsicSize = 'auto ' + Math.max(160, Math.min(1400, group.length * 42)) + 'px';
        article.insertBefore(chunk, group[0]);
        for (var j = 0; j < group.length; j++) chunk.appendChild(group[j]);
        chunks++;
      }
    }
    return chunks;
  }

  function sectionContentWidth(sec, fallback) {
    if (sec && sec.dataset && sec.dataset.docxContentWidth) {
      var cached = parseFloat(sec.dataset.docxContentWidth);
      if (isFinite(cached) && cached > 0) return cached;
    }
    var article = sec ? (sec.querySelector('article') || sec) : null;
    var w = article ? article.clientWidth : 0;
    if (w > 0) return w;
    return fallback || 320;
  }

  function prepareChunk(chunk, contentWidth, scale) {
    try {
      fitImages(chunk, contentWidth);
      layoutTables(chunk, contentWidth);
      fitTabStops(chunk, scale);
      chunk.dataset.docxChunkScale = String(scale);
    } catch (e) {
      /* 单个分块排版失败不阻塞其它分块 */
    }
  }

  function prepareLazyChunk(chunk) {
    if (!chunk || chunk.dataset.docxChunkScale === String(lastScale)) return;
    var sec = chunk.closest ? chunk.closest('section.docx') : null;
    prepareChunk(chunk, sectionContentWidth(sec, 320), lastScale);
  }

  function observeLazyChunks() {
    if (!lazyMode || lazyObserver || !window.IntersectionObserver) return;
    try {
      lazyObserver = new IntersectionObserver(function (entries) {
        for (var i = 0; i < entries.length; i++) {
          if (entries[i] && entries[i].isIntersecting) prepareLazyChunk(entries[i].target);
        }
      }, { root: null, rootMargin: LAZY_MARGIN_PX + 'px 0px', threshold: 0 });
      var chunks = contentEl.querySelectorAll('.docx-lazy-chunk');
      for (var j = 0; j < chunks.length; j++) lazyObserver.observe(chunks[j]);
    } catch (e) {
      lazyObserver = null;
    }
  }

  function prepareVisibleChunks() {
    if (!lazyMode) return;
    var chunks = contentEl.querySelectorAll('.docx-lazy-chunk');
    if (!chunks.length) return;
    var vh = window.innerHeight || document.documentElement.clientHeight || 800;
    var scaleKey = String(lastScale);
    for (var i = 0; i < chunks.length; i++) {
      var chunk = chunks[i];
      if (chunk.dataset.docxChunkScale === scaleKey) continue;
      var rect = chunk.getBoundingClientRect();
      if (rect.bottom < -LAZY_MARGIN_PX || rect.top > vh + LAZY_MARGIN_PX) continue;
      prepareLazyChunk(chunk);
    }
  }

  function scheduleLazyPrepare() {
    if (!lazyMode || lazyScrollScheduled) return;
    lazyScrollScheduled = true;
    setTimeout(function () {
      lazyScrollScheduled = false;
      try {
        prepareVisibleChunks();
      } catch (e) {
        /* ignore */
      }
    }, 40);
  }

  function applyLayout() {
    var wrapper = contentEl.querySelector('.docx-wrapper');
    if (!wrapper) return;
    var sections = contentEl.querySelectorAll('section.docx');
    if (!sections.length) return;

    // 清除历史版本可能留下的整页缩放假样式，统一走流动排版
    wrapper.style.removeProperty('zoom');
    wrapper.style.removeProperty('width');
    wrapper.style.removeProperty('margin');

    var viewportW = document.documentElement.clientWidth || window.innerWidth || 360;
    var wrapperWidth = wrapper.clientWidth || viewportW;
    var availableVisual = Math.max(120, Math.min(wrapperWidth - 16, 860));
    // 以正文字号为基准缩放：手机上不同来源的文档（9pt/10.5pt/12pt）阅读字号保持接近
    var desiredFont = availableVisual < 420 ? 13.3 : (availableVisual < 600 ? 13.8 : 14.5);
    var baseFont = measureBaseFont(sections);
    var scale = Math.max(0.72, Math.min(1.25, desiredFont / baseFont));
    lastScale = scale;
    var sectionLayoutWidth = availableVisual / scale;

    for (var i = 0; i < sections.length; i++) {
      var section = sections[i];
      section.style.setProperty('zoom', String(scale));
      section.style.setProperty('width', sectionLayoutWidth.toFixed(2) + 'px', 'important');
      section.style.setProperty('min-height', '0', 'important');
      section.style.setProperty('height', 'auto', 'important');
      section.style.setProperty('padding', '16px 16px 20px 16px', 'important');
      section.style.setProperty('margin', '0 auto 12px auto', 'important');
      section.style.setProperty('max-width', 'none', 'important');
      section.style.setProperty('overflow', 'visible', 'important');
      section.style.setProperty('background', '#FBF7E8', 'important');
      section.style.setProperty('box-shadow', '0 1px 4px rgba(0, 0, 0, 0.22), 0 0 1px rgba(0, 0, 0, 0.16)', 'important');
    }

    var widths = [];
    for (var j = 0; j < sections.length; j++) {
      var sec = sections[j];
      var article = sec.querySelector('article') || sec;
      var w = article.clientWidth || Math.floor(sectionLayoutWidth - 32);
      widths.push(w);
      sec.dataset.docxContentWidth = String(w);
      flexifyTocLines(sec);
    }

    if (lazyMode) {
      // 先清空分块排版标记，再只处理视口附近的分块；其余分块由 content-visibility 跳过并按需准备
      var lazyChunks = contentEl.querySelectorAll('.docx-lazy-chunk');
      for (var c = 0; c < lazyChunks.length; c++) {
        lazyChunks[c].dataset.docxChunkScale = '';
      }
      prepareVisibleChunks();
    } else {
      for (var k = 0; k < sections.length; k++) {
        var s = sections[k];
        fitImages(s, widths[k]);
        layoutTables(s, widths[k]);
        fitTabStops(s, scale);
      }
    }
  }

  function measureBaseFont(sections) {
    function validSize(el) {
      var v = parseFloat(window.getComputedStyle(el).fontSize);
      return isFinite(v) && v > 0 ? v : 0;
    }
    for (var i = 0; i < sections.length; i++) {
      var bt = sections[i].querySelector('article .docx_bodytext');
      if (bt) {
        var span = bt.querySelector('span') || bt;
        var v = validSize(span);
        if (v > 0) return v;
      }
    }
    // 回退：按正文文字量加权，取最常见的字号（只抽样前 160 个非目录 span，避免长文档全量 getComputedStyle）
    var weights = {};
    var sampled = 0;
    for (var s = 0; s < sections.length && sampled < 160; s++) {
      var spans = sections[s].querySelectorAll('article p span, article > span');
      for (var j = 0; j < spans.length && sampled < 160; j++) {
        var el = spans[j];
        var text = (el.textContent || '').trim();
        if (text.length < 4) continue;
        if (el.querySelector && el.querySelector('span')) continue;
        if (el.closest && el.closest('table')) continue;
        var para = el.closest ? el.closest('p') : el.parentElement;
        var cls = (para && para.className) || '';
        if (/(heading|title|toc)/i.test(String(cls))) continue;
        var size = validSize(el);
        if (size <= 0) continue;
        var key = size.toFixed(1);
        weights[key] = (weights[key] || 0) + text.length;
        sampled++;
      }
    }
    var best = 0;
    var bestWeight = -1;
    for (var k in weights) {
      if (Object.prototype.hasOwnProperty.call(weights, k) && weights[k] > bestWeight) {
        bestWeight = weights[k];
        best = parseFloat(k);
      }
    }
    return best > 0 ? best : 16;
  }

  function scheduleLayout() {
    if (resizeTimer) clearTimeout(resizeTimer);
    resizeTimer = setTimeout(function () {
      resizeTimer = null;
      try {
        applyLayout();
        prepareVisibleChunks();
      } catch (e) {
        /* 布局重算失败不应遮挡已渲染内容 */
      }
    }, 120);
  }

  function scheduleOutline() {
    if (outlineTimer) clearTimeout(outlineTimer);
    var send = function () {
      outlineTimer = null;
      try {
        post('onOutline', { items: collectOutline() });
      } catch (e) {
        post('onOutline', { items: [] });
      }
    };
    if (window.requestIdleCallback) {
      outlineTimer = setTimeout(function () {
        window.requestIdleCallback(send, { timeout: 800 });
      }, 80);
    } else {
      outlineTimer = setTimeout(send, 80);
    }
  }

  async function run() {
    try {
      if (!window.DocxPreview || typeof window.DocxPreview.renderAsync !== 'function') {
        throw new Error('预览组件未加载');
      }

      var response = await fetch('./document.docx', { cache: 'no-store', credentials: 'omit' });
      if (!response.ok) {
        throw new Error('无法获取文档内容（HTTP ' + response.status + '）');
      }
      var buffer = await response.arrayBuffer();
      if (!buffer || buffer.byteLength === 0) {
        throw new Error('文档内容为空');
      }

      await window.DocxPreview.renderAsync(buffer, contentEl, stylesEl, {
        className: 'docx',
        inWrapper: true,
        breakPages: false,
        ignoreLastRenderedPageBreak: true,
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
      fixPrivateUsePseudoContent(stylesEl);
      fixPrivateUsePseudoContent(contentEl);

      try {
        if (document.fonts && document.fonts.ready) await document.fonts.ready;
      } catch (e) {
        /* ignore */
      }

      lazyMode = buildLazyChunks() > 0;
      observeLazyChunks();
      applyLayout();
      hideStatus();

      var sections = contentEl.querySelectorAll('section.docx');
      var textLength = (contentEl.textContent || '').trim().length;
      post('onReady', {
        ok: true,
        sections: sections.length,
        textLength: textLength,
        scale: lastScale,
        lazyChunks: lazyMode ? contentEl.querySelectorAll('.docx-lazy-chunk').length : 0
      });
      scheduleOutline();
    } catch (err) {
      var msg = '文档渲染失败：' + errorMessage(err);
      showError(msg);
      post('onError', msg);
    }
  }

  window.addEventListener('resize', scheduleLayout);
  window.addEventListener('scroll', scheduleLazyPrepare, { passive: true });
  document.addEventListener('scroll', scheduleLazyPrepare, true);
  if (window.visualViewport && window.visualViewport.addEventListener) {
    window.visualViewport.addEventListener('resize', scheduleLayout);
  }

  // 页内禁止任何链接跳转/表单提交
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
