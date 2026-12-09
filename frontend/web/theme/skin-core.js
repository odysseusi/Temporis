/* ============================================================
   Temporis · 皮肤内核 skin-core.js
   - 皮肤目录约定：theme/skins/<id>/{skin.css, skin.js, assets/*}
   - 切换方式：?skin=<id>  /  localStorage / data-skin 属性
   - <img data-img="key"> 由皮肤 skin.js 的 images 映射替换
   ============================================================ */
window.TEMPORIS = (function () {
  var ROOT = window.TEMPORIS_ROOT || "theme/skins/";
  var registry = {};
  var order = [];
  var KEY = "temporis.skin";
  var target = null;

  function register(s) {
    if (!s || !s.id) return;
    if (!s.dir) s.dir = ROOT + s.id + "/";
    if (s.dir.slice(-1) !== "/") s.dir += "/";
    registry[s.id] = s;
    if (order.indexOf(s.id) < 0) order.push(s.id);
  }

  function skinCss(id) { return ROOT + id + "/skin.css?v=26"; }

  function applyImages(id) {
    var s = registry[id];
    if (!s || !s.images) return;
    var nodes = document.querySelectorAll("img[data-img]");
    for (var i = 0; i < nodes.length; i++) {
      var k = nodes[i].getAttribute("data-img");
      if (s.images[k]) nodes[i].src = s.dir + s.images[k];
    }
    /* 背景图交给 CSS 变量，这里只处理需要单独覆盖的装饰图。
       TV 端优先横版 bgWide，缺省回退竖版 bg；手机端恒用 bg。 */
    var isTv = document.documentElement.classList.contains("tv");
    var bgChoice = (isTv && s.bgWide) ? s.bgWide : s.bg;
    if (bgChoice && bgChoice.length) {
      var bgs = document.querySelectorAll(".sb-bg");
      for (var j = 0; j < bgs.length; j++) bgs[j].style.backgroundImage = "url('" + s.dir + bgChoice + "')";
    }
  }

  function paint(id, skipStore) {
    target = id;
    if (!skipStore) { try { localStorage.setItem(KEY, id); } catch (e) {} }
    var html = document.documentElement;
    html.setAttribute("data-skin", id);
    var link = document.getElementById("skin-css");
    if (link) link.setAttribute("href", skinCss(id));
    if (document.body) applyImages(id);
  }

  /* 早调用：决定用哪套皮肤，改 data-skin 与 link */
  function boot() {
    /* 嵌入模式：只渲染机壳，供切换台与总览页 iframe 使用 */
    try {
      if (/[?&]embed=1/.test(location.search)) document.documentElement.classList.add("embed");
    } catch (e) {}
    var q = null;
    try { q = new URLSearchParams(location.search).get("skin"); } catch (e) {}
    var saved = null;
    try { saved = localStorage.getItem(KEY); } catch (e) {}
    var id = q || saved || document.documentElement.getAttribute("data-skin") || "storybook";
    paint(id, !q);

    /* 若该皮肤未注册，补加载 skin.js（提供素材映射） */
    if (!registry[id]) {
      var sc = document.createElement("script");
      sc.src = ROOT + id + "/skin.js";
      sc.onerror = function () {
        if (id !== "storybook") { paint("storybook"); loadScript(ROOT + "storybook/skin.js", function () { applyImages("storybook"); }); }
      };
      sc.onload = function () { if (document.body) applyImages(id); };
      document.head.appendChild(sc);
    }
    return id;
  }

  function loadScript(src, cb) {
    var s = document.createElement("script");
    s.src = src; s.onload = cb; document.head.appendChild(s);
  }

  /* 运行时切换（供 switcher / 设置页调用） */
  function switchTo(id) {
    if (registry[id]) { paint(id); return; }
    loadScript(ROOT + id + "/skin.js", function () { paint(id); });
  }

  function list() {
    return order.map(function (id) { return registry[id]; });
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", function () { if (target) applyImages(target); });
  } else if (target) {
    applyImages(target);
  }

  return { register: register, boot: boot, paint: paint, switchTo: switchTo, list: list, registry: registry };
})();