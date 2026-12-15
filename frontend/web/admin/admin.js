/* ==========================================================================
   Temporis 管理台 · 数据层
   七个模块全部对接真实接口；无接口的能力在界面上显式标注，不用假数据。
   ========================================================================== */
(function () {
  "use strict";

  var $ = function (s, r) { return (r || document).querySelector(s); };
  var $$ = function (s, r) { return Array.prototype.slice.call((r || document).querySelectorAll(s)); };

  var PROFILE_KEY = "profile_id";
  var PROFILE_HUES = { violet: 262, amber: 38, teal: 172, rose: 340, sky: 210 };
  var COLOR_LABEL = { violet: "紫", amber: "橙", teal: "青", rose: "玫", sky: "蓝" };
  var COLOR_ORDER = ["amber", "sky", "teal", "rose", "violet"];

  var ICONS = {
    flame: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-linecap="round"><path d="M12 3s5 4.5 5 9a5 5 0 0 1-10 0c0-1.6.7-2.9 1.5-4"/></svg>',
    clock: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-linecap="round"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/></svg>',
    check: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-linecap="round"><path d="M20 6 9 17l-5-5"/></svg>',
    book: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-linecap="round"><path d="M4 5.5A2.5 2.5 0 0 1 6.5 3H20v16H6.5A2.5 2.5 0 0 0 4 21.5z"/><path d="M4 5.5V21.5"/></svg>',
    chart: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-linecap="round"><path d="M4 20V10M10 20V4M16 20v-8M2 20h20"/></svg>',
    db: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-linecap="round"><ellipse cx="12" cy="6" rx="8" ry="3"/><path d="M4 6v6c0 1.7 3.6 3 8 3s8-1.3 8-3V6M4 12v6c0 1.7 3.6 3 8 3s8-1.3 8-3v-6"/></svg>',
    tv: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-linecap="round"><rect x="3" y="6" width="18" height="12" rx="2"/><path d="M8 21h8"/></svg>'
  };

  var State = {
    profile: "p-kids",
    profiles: [],
    planInfo: null,
    month: null,          // Date，当月 1 日
    selectedDay: null,    // ISO
    calDays: {},
    words: null,          // 当日词包 /api/words
    view: "overview",
    busy: {},
    libTab: "book",
    lib: { prefix: "", q: "", offset: 0, items: [], matched: 0, seriesLoaded: false, audio: [] },
    video: { prefix: "", q: "" },
    player: { index: -1, queue: [], timer: null },
    audioBrowse: { prefix: "", q: "", added: {} },
    formFilled: false,
    lastBackup: null
  };

  /* ---------------------------------------------------------------- 基础工具 */

  function esc(s) {
    return String(s == null ? "" : s).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }

  function iso(d) {
    var m = d.getMonth() + 1, day = d.getDate();
    return d.getFullYear() + "-" + (m < 10 ? "0" : "") + m + "-" + (day < 10 ? "0" : "") + day;
  }

  function parseISO(s) {
    var p = String(s).split("-");
    return new Date(+p[0], +p[1] - 1, +p[2]);
  }

  function cnDate(d) {
    var wd = ["日", "一", "二", "三", "四", "五", "六"][d.getDay()];
    return (d.getMonth() + 1) + " 月 " + d.getDate() + " 日 · 周" + wd;
  }

  function pct(v) {
    if (v == null || isNaN(v)) return "—";
    return Math.round(v * 100) + "%";
  }

  function sizeMB(n) {
    if (!n) return "—";
    return (n / 1048576).toFixed(1) + " MB";
  }

  function uniq(list) {
    var out = [];
    (list || []).forEach(function (x) { if (out.indexOf(x) < 0) out.push(x); });
    return out;
  }

  function folderOf(rel) {
    var s = String(rel || "").replace(/\\/g, "/");
    var i = s.lastIndexOf("/");
    return i > 0 ? s.slice(0, i) : "根目录";
  }

  async function api(path, opts) {
    opts = opts || {};
    var ctl = new AbortController();
    var timer = setTimeout(function () { ctl.abort(); }, opts.timeout || 20000);
    var init = { method: opts.method || "GET", cache: "no-store", signal: ctl.signal, headers: {} };
    if (opts.body != null) {
      init.body = typeof opts.body === "string" ? opts.body : JSON.stringify(opts.body);
      init.headers["Content-Type"] = "application/json";
    }
    try {
      var res = await fetch(path, init);
      var text = await res.text();
      var data = null;
      try { data = text ? JSON.parse(text) : null; } catch (e) { data = text; }
      if (!res.ok) {
        var detail = data && data.detail;
        if (Array.isArray(detail)) detail = detail.map(function (x) { return x.msg || JSON.stringify(x); }).join("；");
        var err = new Error(detail || ("HTTP " + res.status));
        err.status = res.status;
        throw err;
      }
      return data;
    } catch (e) {
      if (e.name === "AbortError") {
        var te = new Error("请求超时，接口未在 " + Math.round((opts.timeout || 20000) / 1000) + " 秒内返回");
        te.timeout = true;
        throw te;
      }
      throw e;
    } finally {
      clearTimeout(timer);
    }
  }

  var toastTimer;
  function toast(msg, isErr) {
    var el = $("#toast");
    el.textContent = msg;
    el.classList.toggle("err", !!isErr);
    el.classList.add("show");
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { el.classList.remove("show"); }, isErr ? 3200 : 1800);
  }

  function emptyBox(title, desc) {
    return '<div class="empty"><b>' + esc(title) + "</b>" + (desc ? esc(desc) : "") + "</div>";
  }

  function skel(rows) {
    var out = "";
    for (var i = 0; i < (rows || 3); i++) out += '<div class="skeleton" style="margin:10px 0;width:' + (86 - i * 9) + '%"></div>';
    return out;
  }

  /* ---------------------------------------------------------------- 状态映射 */

  function kindBadge(kind) {
    if (kind === "video") return '<span class="badge b-video">视频</span>';
    if (kind === "audio") return '<span class="badge b-audio">音频</span>';
    if (kind === "document") return '<span class="badge b-doc">绘本</span>';
    return '<span class="badge st-skip">' + esc(kind || "任务") + "</span>";
  }

  function statusBadge(st) {
    if (st === "done") return '<span class="badge st-done">已完成</span>';
    if (st === "partial") return '<span class="badge st-defer">部分完成</span>';
    if (st === "skipped") return '<span class="badge st-skip">已跳过</span>';
    return '<span class="badge st-doing">待完成</span>';
  }

  /* ---------------------------------------------------------------- 皮肤 / 档案 */

  function currentSkin() {
    return document.documentElement.getAttribute("data-skin") || "storybook";
  }

  function renderSkins() {
    var box = $("#skinSwitch");
    box.innerHTML = "";
    (window.TEMPORIS.list() || []).forEach(function (s) {
      var b = document.createElement("button");
      b.textContent = s.zh || s.name || s.id;
      if (s.id === currentSkin()) b.classList.add("on");
      b.onclick = function () {
        window.TEMPORIS.switchTo(s.id);
        renderSkins();
      };
      box.appendChild(b);
    });
  }

  function renderProfileSeg() {
    var box = $("#profileSeg");
    box.innerHTML = "";
    State.profiles.forEach(function (p) {
      var b = document.createElement("button");
      b.textContent = p.name;
      if (p.id === State.profile) b.classList.add("on");
      b.onclick = function () {
        if (p.id === State.profile) return;
        localStorage.setItem(PROFILE_KEY, p.id);
        location.reload();
      };
      box.appendChild(b);
    });
  }

  function renderSideProfile() {
    var p = State.profiles.filter(function (x) { return x.id === State.profile; })[0] || State.profiles[0];
    $("#sideName").textContent = p ? p.name : "—";
    $("#sidePid").textContent = p ? "当前档案 · " + p.id : "当前档案";
    $("#sideAvatar").textContent = p ? String(p.name).slice(0, 1) : "·";
  }

  function setSideSvc(list) {
    $("#sideSvc").innerHTML = list.map(function (x) {
      return '<div class="row"><span class="dot ' + x.state + '"></span>' + esc(x.text) + "</div>";
    }).join("");
  }

  function setSideVersion(version) {
    var box = $("#sideVersion");
    if (!box) return;
    var v = version ? String(version).replace(/^v/, "") : "";
    box.textContent = v ? "Temporis v" + v : "Temporis 版本未知";
  }

  /* ---------------------------------------------------------------- 路由 */

  var TITLES = {
    overview: ["仪表盘", "今日学习概览与服务状态"],
    plan: ["课表管理", "导入课表、月历排期与任务调整"],
    library: ["资料库", "绘本 / 音频 / 视频媒体管理"],
    records: ["学习记录", "周报、掌握度与素材消耗"],
    profiles: ["儿童档案", "多档案切换、新建与维护"],
    speakers: ["音箱与播报", "播放组、队列与晨间播报"],
    xm: ["小爱音乐", "小米登录、设备、播放、曲库与歌单"],
    system: ["系统与服务", "健康检查、备份与维护"]
  };

  var LOADERS = {
    overview: loadOverview,
    plan: loadPlan,
    library: loadLibrary,
    records: loadRecords,
    profiles: loadProfiles,
    speakers: loadSpeakers,
    xm: loadXm,
    system: loadSystem
  };

  function activate(view, skipHash) {
    if (!TITLES[view]) view = "overview";
    if (State.view === "speakers" && view !== "speakers" && State.player.timer) {
      clearInterval(State.player.timer);
      State.player.timer = null;
    }
    State.view = view;
    $$("#nav .item").forEach(function (n) { n.classList.toggle("on", n.dataset.view === view); });
    $$(".view").forEach(function (v) { v.classList.toggle("on", v.id === "v-" + view); });
    $("#pageTitle").textContent = TITLES[view][0];
    $("#pageSub").textContent = TITLES[view][1];
    if (!skipHash && location.hash !== "#" + view) history.replaceState(null, "", "#" + view);
    var fn = LOADERS[view];
    if (fn) fn();
  }

  function refreshCurrent() {
    var fn = LOADERS[State.view];
    if (fn) fn();
  }

  /* ---------------------------------------------------------------- 1. 仪表盘 */

  function statCard(icon, label, value, unit, foot) {
    return '<div class="stat"><div class="lb"><span class="ic">' + ICONS[icon] + "</span>" + esc(label) + "</div>" +
      '<div class="num">' + esc(value) + (unit ? "<small>" + esc(unit) + "</small>" : "") + "</div>" +
      '<div class="foot">' + esc(foot || "") + "</div></div>";
  }

  function budgetBar(label, used, cap, isNew) {
    var w = cap > 0 ? Math.min(100, Math.round(used * 100 / cap)) : 0;
    return '<div class="line"><span>' + esc(label) + "</span>" +
      '<div class="track"><i class="' + (isNew ? "new" : "") + '" style="width:' + w + '%"></i></div>' +
      "<b>" + used + " / " + cap + " 分</b></div>";
  }

  async function loadOverview() {
    if (State.busy.overview) return;
    State.busy.overview = true;
    var pid = State.profile, today = iso(new Date());
    try {
      var r = await Promise.allSettled([
        api("/api/plan/info?profile_id=" + encodeURIComponent(pid)),
        api("/api/plan/today?profile_id=" + encodeURIComponent(pid) + "&date=" + today),
        api("/api/stats/report?profile_id=" + encodeURIComponent(pid) + "&week_of=" + today),
        api("/api/admin/health"),
        api("/api/media/status", { timeout: 12000 }),
        api("/api/speakers", { timeout: 8000 }),
        api("/api/broadcast")
      ]);
      var info = r[0].status === "fulfilled" ? r[0].value : null;
      var td = r[1].status === "fulfilled" ? r[1].value : null;
      var rep = r[2].status === "fulfilled" ? r[2].value : null;
      var health = r[3].status === "fulfilled" ? r[3].value : null;
      var jf = r[4].status === "fulfilled" ? r[4].value : { ok: false, error: r[4].reason && r[4].reason.message };
      var sp = r[5].status === "fulfilled" ? r[5].value : null;
      var bc = r[6].status === "fulfilled" ? r[6].value : null;

      var items = (td && td.items) || [];
      var doneCount = items.filter(function (i) { return i.status === "done"; }).length;
      var budget = (td && td.budget) || {};
      State.today = td;
      State.report = rep;

      var budgetDay = (info && info.daily_budget_min) || budget.total_min || 0;
      $("#ovStats").innerHTML = [
        statCard("flame", "连续学习", rep ? rep.streak.current : "—", "天",
          rep ? "最佳纪录 " + rep.streak.best + " 天" : "暂无记录"),
        statCard("clock", "本周时长", rep ? rep.this_week.study_min : "—", "分钟",
          "日预算 " + (budgetDay || "—") + " 分钟"),
        statCard("check", "本周完成", rep ? rep.this_week.done : "—",
          rep ? "/ " + rep.this_week.planned + " 项" : "",
          rep ? "完成率 " + pct(rep.this_week.completion_rate) : "暂无记录"),
        statCard("book", "今日任务", items.length, "项", "已完成 " + doneCount + " / " + items.length)
      ].join("");

      $("#ovTaskMeta").textContent = budget.review_cap_min != null
        ? "复习 " + budget.review_used_min + "/" + budget.review_cap_min + " 分 · 新学 " + budget.new_used_min + "/" + budget.new_cap_min + " 分"
        : "—";

      $("#ovBudget").innerHTML = budget.review_cap_min != null
        ? budgetBar("复习", budget.review_used_min, budget.review_cap_min, false) +
          budgetBar("新学", budget.new_used_min, budget.new_cap_min, true)
        : '<p class="note">' + (td ? "今日无预算数据" : "今日计划未取到（可能尚未导入课表）") + "</p>";

      $("#ovTasks").innerHTML = items.length
        ? '<div class="table-wrap"><table class="table"><thead><tr><th>类型</th><th>标题</th><th>时长</th><th>状态</th><th></th></tr></thead><tbody>' +
          items.map(function (it) {
            var isReview = it.type === "review";
            var action = (!isReview && it.status !== "done")
              ? '<button class="btn sm p" data-act="complete" data-id="' + it.id + '" data-date="' + today + '">完成</button>'
              : (isReview ? '<span class="note">儿童端反馈</span>' : "");
            return "<tr><td>" + kindBadge(it.kind) + "</td>" +
              '<td><div class="title">' + esc(it.title) + '</div><div class="meta">' +
              (isReview ? "复习 · 到期 " + esc(it.due_date || "") + " · 第 " + ((it.interval_index || 0) + 1) + " 次"
                : "新学" + (it.progress ? " · 已看 " + pct(it.progress.percent) : "")) + "</div></td>" +
              '<td class="num">' + (it.duration_min || 0) + " 分</td>" +
              "<td>" + statusBadge(it.status) + "</td>" +
              '<td class="row-actions">' + action + "</td></tr>";
          }).join("") + "</tbody></table></div>"
        : emptyBox("今日没有排期", "导入课表或到课表管理里查看其他日期");

      var spDevices = (sp && sp.devices) || [];
      var spSelected = (sp && sp.selected) || [];
      $("#ovServices").innerHTML = [
        svcRow("后端服务", "/api/admin/health · " + (health ? "v" + health.version : "无响应"),
          health && health.ok ? ["st-done", "在线"] : ["st-skip", "离线"]),
        svcRow("本地媒体服务", jf && jf.ok ? (jf.name || "本地流") + " · " + uniq(jf.roots || []).length + " 个视频目录" : "视频目录不可达",
          jf && jf.ok ? ["st-done", "在线"] : ["st-skip", "未连接"]),
        svcRow("音箱", sp ? (spDevices.length ? spDevices.length + " 台可见 · 播放组 " + spSelected.length + " 台" : "未探测到设备") : "探测失败",
          sp && spSelected.length ? ["st-done", "在线"] : ["st-skip", "未就绪"]),
        svcRow("晨间播报", bc ? (bc.enabled ? bc.time + " 自动播报" : "未启用") : "读取失败",
          bc && bc.enabled ? ["st-done", "启用"] : ["st-skip", "关闭"])
      ].join("");
      $("#ovSvcMeta").textContent = new Date().toLocaleTimeString("zh-CN", { hour: "2-digit", minute: "2-digit" });

      setSideVersion(health && health.version);
      setSideSvc([
        { state: health && health.ok ? "ok" : "bad", text: health && health.ok ? "后端服务正常" : "后端服务异常" },
        { state: jf && jf.ok ? "ok" : "warn", text: jf && jf.ok ? "本地媒体正常" : "媒体目录异常" },
        { state: spSelected.length ? "ok" : "warn", text: spSelected.length ? "音箱 " + spSelected.length + " 台在线" : "音箱未就绪" }
      ]);
    } catch (e) {
      $("#ovStats").innerHTML = emptyBox("数据加载失败", e.message);
    } finally {
      State.busy.overview = false;
    }
  }

  function svcRow(name, desc, badge) {
    return '<div class="row-line"><div class="info"><b>' + esc(name) + "</b><span>" + esc(desc) + "</span></div>" +
      '<span class="badge ' + badge[0] + '">' + esc(badge[1]) + "</span></div>";
  }

  /* ---------------------------------------------------------------- 2. 课表管理 */

  function monthRange(d) {
    var start = new Date(d.getFullYear(), d.getMonth(), 1);
    var end = new Date(d.getFullYear(), d.getMonth() + 1, 0);
    return { start: start, end: end };
  }

  async function loadPlan() {
    if (State.busy.plan) return;
    State.busy.plan = true;
    if (!State.month) State.month = new Date(new Date().getFullYear(), new Date().getMonth(), 1);
    if (!State.selectedDay) State.selectedDay = iso(new Date());
    $("#calGrid").innerHTML = '<div style="grid-column:1/-1">' + skel(4) + "</div>";
    $("#planDay").innerHTML = skel(4);
    $("#wordPack").innerHTML = skel(3);
    try {
      loadWords();
      var info = await api("/api/plan/info?profile_id=" + encodeURIComponent(State.profile)).catch(function (e) {
        return { error: e.message };
      });
      State.planInfo = info && !info.error ? info : null;
      renderPlanMeta(info);
      loadPlanLock();
      if (!State.formFilled) fillPlanForm(info);

      var rg = monthRange(State.month);
      var cal = await api("/api/plan/calendar?profile_id=" + encodeURIComponent(State.profile) +
        "&start=" + iso(rg.start) + "&end=" + iso(rg.end), { timeout: 25000 });
      State.calDays = (cal && cal.days) || {};
      renderCalendar();
      renderPlanDay();
    } catch (e) {
      $("#calGrid").innerHTML = '<div style="grid-column:1/-1">' + emptyBox("月历加载失败", e.message) + "</div>";
      $("#planDay").innerHTML = emptyBox("任务加载失败", e.message);
    } finally {
      State.busy.plan = false;
    }
  }

  function renderPlanMeta(info) {
    var box = $("#planMeta");
    if (!info || info.error) {
      box.innerHTML = "尚未导入课表" + (info && info.error && info.error !== "尚未导入课表" ? "：" + esc(info.error) : "");
      return;
    }
    var rests = info.rest_dates || [];
    var rest = rests.length > 8
      ? rests.slice(0, 8).join("、") + " 等 " + rests.length + " 天"
      : (rests.join("、") || "无");
    box.innerHTML = "<b>" + esc(info.plan_id) + "</b> · v" + info.version + " · " +
      esc(info.start_date) + " → " + esc(info.end_date) + "<br>日预算 " + info.daily_budget_min + " 分 · 最大 " +
      (info.max_budget_min || info.daily_budget_min) + " 分 · 缓冲 " + info.buffer_days + " 天 · 休息日 " + esc(rest) +
      (info.relative_schedule ? " · <b>自动排程（周末/法定假日跳过）</b>" : "") +
      (info.hard_deadline ? " · 硬截止 " + esc(info.hard_deadline) : "");
  }

  function fillPlanForm(info) {
    var base = new Date();
    // 已导入的相对排程课表回显开关；未导入时默认开启「从导入当天排程」。
    $("#pfRelative").checked = !(info && info.relative_schedule === false);
    syncRelativeForm();
    $("#pfStart").value = info && info.start_date ? info.start_date : iso(base);
    $("#pfEnd").value = info && info.end_date ? info.end_date : iso(new Date(base.getFullYear(), base.getMonth() + 1, 0));
    $("#pfPlanId").value = info && info.plan_id ? info.plan_id + "-next" : "plan-" + iso(base).slice(0, 7);
    $("#pfBudget").value = info && info.daily_budget_min ? info.daily_budget_min : 30;
    $("#pfMax").value = info && info.max_budget_min ? info.max_budget_min : "";
    $("#pfBuffer").value = info && info.buffer_days != null ? info.buffer_days : 0;
    State.formFilled = true;
  }

  function dayState(items, dateIso) {
    if (!items || !items.length) {
      var rest = (State.planInfo && State.planInfo.rest_dates) || [];
      return rest.indexOf(dateIso) >= 0 ? "rest" : "empty";
    }
    if (items.every(function (i) { return i.status === "done"; })) return "done";
    if (items.some(function (i) { return i.type === "review"; })) return "review";
    return "new";
  }

  function renderCalendar() {
    var rg = monthRange(State.month);
    $("#calTitle").textContent = State.month.getFullYear() + " 年 " + (State.month.getMonth() + 1) + " 月";
    var first = rg.start;
    var lead = (first.getDay() + 6) % 7; // 周一起
    var cells = [];
    for (var i = 0; i < lead; i++) cells.push('<div class="cal-cell empty"></div>');
    for (var day = 1; day <= rg.end.getDate(); day++) {
      var dt = new Date(first.getFullYear(), first.getMonth(), day);
      var key = iso(dt);
      var items = State.calDays[key] || [];
      var st = dayState(items, key);
      var cls = ["cal-cell", st];
      if (st === "empty") cls = ["cal-cell"];
      if (key === iso(new Date())) cls.push("today");
      if (key === State.selectedDay) cls.push("sel");
      var dots = "";
      if (items.length) {
        var shown = items.slice(0, 3).map(function (it) {
          var c = it.status === "done" ? "var(--sage)" : (it.type === "review" ? "var(--gold)" : "var(--orange)");
          return '<i style="background:' + c + '"></i>';
        }).join("");
        dots = '<div class="dots">' + shown + (items.length > 3 ? '<i style="background:transparent"></i>' : "") + "</div>";
      }
      cells.push('<div class="' + cls.join(" ") + '" data-date="' + key + '">' +
        "<b>" + day + "</b>" + dots +
        '<span class="cnt">' + (items.length ? items.length + " 项" : (st === "rest" ? "休息" : "")) + "</span></div>");
    }
    $("#calGrid").innerHTML = cells.join("");
  }

  function renderPlanDay() {
    var key = State.selectedDay;
    var items = State.calDays[key] || [];
    var d = parseISO(key);
    $("#planDayMeta").textContent = cnDate(d) + " · " + items.length + " 项";
    if (!items.length) {
      $("#planDay").innerHTML = emptyBox("这天没有安排", (State.planInfo && (State.planInfo.rest_dates || []).indexOf(key) >= 0) ? "课表里标记为休息日" : "可在上方导入新课表");
      return;
    }
    $("#planDay").innerHTML = '<div class="table-wrap"><table class="table"><thead><tr>' +
      "<th>类型</th><th>标题</th><th>时长</th><th>状态</th><th class=\"row-actions\">操作</th></tr></thead><tbody>" +
      items.map(function (it) {
        var isReview = it.type === "review";
        var acts = "";
        if (!isReview) {
          if (it.status !== "done") {
            acts += '<button class="btn sm g" data-act="complete" data-id="' + it.id + '" data-date="' + key + '">完成</button>';
          }
          acts += '<button class="btn sm p" data-act="defer" data-id="' + it.id + '" data-date="' + key + '">顺延</button>';
          if (it.status !== "done") {
            acts += '<button class="btn sm danger" data-act="skip" data-id="' + it.id + '" data-date="' + key + '">跳过</button>';
          }
        } else {
          acts = '<span class="note">儿童端反馈</span>';
        }
        return "<tr><td>" + kindBadge(it.kind) + (isReview ? ' <span class="badge b-review">复习</span>' : "") + "</td>" +
          '<td><div class="title">' + esc(it.title) + "</div></td>" +
          '<td class="num">' + (it.duration_min || 0) + " 分</td>" +
          "<td>" + statusBadge(it.status) + "</td>" +
          '<td class="row-actions">' + acts + "</td></tr>";
      }).join("") + "</tbody></table></div>";
  }

  /* ---------------- 今日词包：逐词「已会」，与任务排期解耦 ---------------- */

  async function loadWords() {
    var day = State.selectedDay || iso(new Date());
    try {
      var d = await api("/api/words?profile_id=" + encodeURIComponent(State.profile) +
        "&date=" + encodeURIComponent(day));
      State.words = d;
      renderWordPack();
    } catch (e) {
      State.words = null;
      $("#wordPack").innerHTML = emptyBox("词包加载失败", e.message);
    }
  }

  function renderWordPack() {
    var d = State.words;
    var day = State.selectedDay || iso(new Date());
    $("#wordDayMeta").textContent = cnDate(parseISO(day)) +
      (d ? " · 已会 " + d.known_count + "/" + d.items.length : "");
    if (!d || !d.items.length) {
      $("#wordPack").innerHTML = emptyBox("这天没有词包", "课表任务未带主题/词时无需逐词标记");
      return;
    }
    var locked = !!State.planLocked;
    function group(label, list, color) {
      if (!list.length) return "";
      return '<div class="wp-group"><div class="wp-label" style="color:' + color + '">' + esc(label) + "</div>" +
        '<div class="wp-grid">' + list.map(function (w) {
          var isKnown = w.status === "known";
          return '<div class="wp-word' + (isKnown ? " is-known" : "") + '">' +
            '<div class="wp-name"><b>' + esc(w.word) + "</b>" +
            (w.tier ? '<span class="wp-tier">' + esc(w.tier) + "</span>" : "") +
            (isKnown ? '<span class="wp-known">✓ 已会</span>' : "") + "</div>" +
            '<button class="btn sm ' + (isKnown ? "p" : "g") + '" data-word="' + esc(w.word_key) +
            '" data-known="' + (isKnown ? "1" : "0") + '" data-tier="' + esc(w.tier || "") +
            '" data-src="' + (w.source_task_id || 0) + '"' + (locked ? " disabled" : "") + ">" +
            (isKnown ? "撤销" : "已会") + "</button></div>";
        }).join("") + "</div></div>";
    }
    $("#wordPack").innerHTML =
      group("新学", d.items.filter(function (w) { return w.group === "learn"; }), "var(--orange)") +
      group("复习", d.items.filter(function (w) { return w.group === "review"; }), "var(--gold)") +
      (locked ? '<p class="note">课表已锁定，逐词标记不可用。</p>' : "");
  }

  async function wordAction(btn) {
    if (btn.disabled) return;
    btn.disabled = true;
    var word = btn.getAttribute("data-word");
    var known = btn.getAttribute("data-known") === "1";
    var day = State.selectedDay || iso(new Date());
    try {
      if (!known) {
        await api("/api/words/known", {
          method: "POST",
          body: {
            profile_id: State.profile, word: word, tier: btn.getAttribute("data-tier") || "",
            date: day, source_task_id: +(btn.getAttribute("data-src") || 0),
          },
        });
        toast("已标记：" + word);
      } else {
        await api("/api/words/known", {
          method: "DELETE", body: { profile_id: State.profile, word: word },
        });
        toast("已撤销：" + word);
      }
      await loadWords();
    } catch (e) {
      toast(e.message, true);
      btn.disabled = false;
    }
  }

  async function slotAction(id, action, dateStr, btn) {
    if (btn) btn.disabled = true;
    try {
      var body = { action: action };
      if (action === "complete") body.date = dateStr;
      if (action === "skip") body.date = dateStr;
      await api("/api/plan/slot/" + id, { method: "PATCH", body: body });
      toast({ complete: "已标记完成", defer: "已顺延一天", skip: "已学会，1周/1月/4月后复习，后续新学提前一天" }[action] || "已处理");
      await loadPlan();
      if (State.today) loadOverview();
    } catch (e) {
      toast(e.message, true);
      if (btn) btn.disabled = false;
    }
  }

  function syncRelativeForm() {
    var on = $("#pfRelative").checked;
    $("#pfStartWrap").classList.toggle("hide", on);
    $("#pfEndWrap").classList.toggle("hide", on);
    $("#pfRuleNote").textContent = on
      ? "默认模式：按 JSON 中 days 的先后顺序，从导入当天起依次排到工作日；周末与国家法定假日自动跳过，调休补班的周末照常排课。JSON 里原先写的日期会被忽略，无需修改旧文件。关闭开关则回到固定日期导入。"
      : "固定日期模式：使用 JSON 里每个 day 的 date（或下方填写的开始/结束日期），适合精确指定某一天；周末与法定假日不会自动跳过。";
  }

  async function importPlan() {
    var raw = $("#pfJson").value.trim();
    var payload = {};
    var relative = $("#pfRelative").checked;
    if (raw) {
      try {
        payload = JSON.parse(raw);
      } catch (e) {
        toast("课表 JSON 解析失败：" + e.message, true);
        return;
      }
    }
    var pid = State.profile;
    // 多用户课表：始终导入给当前选中的用户，不再被 JSON 内的 profile_id 覆盖，
    // 否则切换用户后再导入同一份课表仍会写回原用户、并误报版本已存在。
    payload.profile_id = pid;
    payload.plan_id = payload.plan_id || $("#pfPlanId").value.trim();
    payload.relative_schedule = relative;
    if (relative) {
      // 相对排程：日期全部由后端计算，清掉 JSON 里的固定日期与休息日，
      // 避免旧文件里的 start/end/rest/hard_deadline 干扰新排程。
      delete payload.start_date;
      delete payload.end_date;
      delete payload.rest_dates;
      delete payload.hard_deadline;
      payload.days = (payload.days || []).map(function (d) {
        delete d.date;
        return d;
      });
    } else {
      payload.start_date = payload.start_date || $("#pfStart").value;
      payload.end_date = payload.end_date || $("#pfEnd").value;
    }
    payload.daily_budget_min = payload.daily_budget_min || Number($("#pfBudget").value);
    payload.max_budget_min = payload.max_budget_min != null ? payload.max_budget_min
      : ($("#pfMax").value ? Number($("#pfMax").value) : null);
    payload.buffer_days = payload.buffer_days != null ? payload.buffer_days : Number($("#pfBuffer").value || 0);
    if (!payload.plan_id) { toast("请填写计划 ID", true); return; }
    if (!relative && (!payload.start_date || !payload.end_date)) {
      toast("请填写开始与结束日期", true); return;
    }

    var btn = $("#planImport");
    btn.disabled = true;
    try {
      var r = await api("/api/plan/import", { method: "POST", body: payload, timeout: 60000 });
      var prefix = r && r.replaced
        ? "课表已覆盖重建（原 v" + r.version + "，" + ((r.replaced_tasks_archived) || 0) + " 个旧任务归档）："
        : "课表已导入：";
      toast(prefix + ((r && r.created) || 0) + " 个任务");
      State.calDays = {};
      State.formFilled = false;
      await loadPlan();
      loadOverview();
    } catch (e) {
      toast("导入失败：" + e.message, true);
    } finally {
      btn.disabled = false;
    }
  }

  /* ---------------------------------------------------------------- 课表维护：格式化 / 锁定 */
  function currentProfileName() {
    var p = (State.profiles || []).filter(function (x) { return x.id === State.profile; })[0];
    return p ? p.name : "";
  }

  function refreshFormatBtn() {
    var input = $("#planFormatConfirm");
    if (!input) return;
    var name = currentProfileName();
    var disabled = !name || State.planLocked || input.value.trim() !== name;
    $$("#maintTasksBtn, #maintReviewsBtn, #maintMasteryBtn").forEach(function (b) {
      b.disabled = disabled;
    });
  }

  async function loadPlanLock() {
    if (!$("#planLockTitle")) return;
    try {
      var r = await api("/api/admin/plan-lock?profile_id=" + encodeURIComponent(State.profile));
      State.planLocked = !!r.locked;
      $("#planLockTitle").textContent = "课表与复习计划：" + (r.locked ? "已锁定" : "未锁定");
      $("#planLockDesc").textContent = r.locked
        ? "已锁定：导入、重排、完成/跳过、复习反馈等所有变更均被拒绝。"
        : "未锁定：课表与复习计划可正常变更。";
      $("#planLockBtn").textContent = r.locked ? "解除锁定" : "一键锁定";
      $("#planLockBtn").disabled = false;
      $("#planFormatConfirm").disabled = r.locked;
      refreshFormatBtn();
      if (State.words) renderWordPack();
    } catch (e) {
      $("#planLockTitle").textContent = "锁定状态读取失败：" + e.message;
      $("#planLockBtn").disabled = true;
    }
  }

  async function setPlanLock(locked) {
    var btn = $("#planLockBtn");
    btn.disabled = true;
    try {
      await api("/api/admin/plan-lock", {
        method: "POST", body: { profile_id: State.profile, locked: locked }
      });
      toast(locked ? "课表与复习计划已锁定" : "已解除锁定");
      await loadPlanLock();
    } catch (e) {
      toast("锁定操作失败：" + e.message, true);
    } finally {
      btn.disabled = false;
    }
  }

  var MAINT_KINDS = {
    tasks: {
      path: "/api/admin/maintenance/tasks",
      msg: function (d) {
        return "已清理 " + (d.tasks_deleted || 0) + " 个任务，"
          + (d.tasks_archived || 0) + " 个复习引用任务保留为归档";
      }
    },
    reviews: {
      path: "/api/admin/maintenance/reviews",
      msg: function (d) {
        return "已按 " + (d.known_words || 0) + " 个固化词重建 "
          + (d.reviews_created || 0) + " 条复习";
      }
    },
    mastery: {
      path: "/api/admin/maintenance/mastery",
      msg: function (d) {
        return "已重置 " + (d.words_reset || 0) + " 个固化词，"
          + "移除 " + (d.reviews_removed || 0) + " 条未完成复习";
      }
    }
  };

  async function runMaintenance(kind, btn) {
    var cfg = MAINT_KINDS[kind];
    var name = currentProfileName();
    if ($("#planFormatConfirm").value.trim() !== name) {
      toast("请准确输入当前档案名", true);
      return;
    }
    btn.disabled = true;
    try {
      var r = await api(cfg.path, {
        method: "POST", body: { profile_id: State.profile, confirm: true }, timeout: 60000
      });
      toast(cfg.msg(r.result || {}));
      $("#planFormatConfirm").value = "";
      State.calDays = {};
      State.formFilled = false;
      await loadPlan();
      loadOverview();
      loadWords();
    } catch (e) {
      toast("格式化失败：" + e.message, true);
    } finally {
      refreshFormatBtn();
    }
  }

  /* ---------------------------------------------------------------- 3. 资料库 */

  function setLibTab(tab) {
    State.libTab = tab;
    $$("#libSeg button").forEach(function (b) { b.classList.toggle("on", b.dataset.lib === tab); });
    var isBook = tab === "book";
    $("#libChips").style.display = isBook ? "" : "none";
    $("#libSearch").style.display = tab === "video" ? "none" : "";
    $("#libSearch").placeholder = tab === "audio" ? "搜索音频文件名…" : "搜索绘本名 / 系列…";
    $("#libSearch").value = tab === "book" ? State.lib.q : "";
    if (tab === "book") renderBookChips();
    loadLibrary();
  }

  function renderBookChips() {
    var box = $("#libChips");
    if (!State.lib.series) { box.innerHTML = ""; return; }
    var html = '<span class="chip' + (State.lib.prefix ? "" : " on") + '" data-prefix="">全部书架</span>';
    State.lib.series.slice(0, 8).forEach(function (s) {
      html += '<span class="chip' + (State.lib.prefix === s.name ? " on" : "") + '" data-prefix="' + esc(s.name) + '">' +
        esc(s.name) + " · " + s.count + "</span>";
    });
    box.innerHTML = html;
  }

  async function loadLibrary() {
    var tab = State.libTab;
    if (tab === "book") return loadBooks(true);
    if (tab === "audio") return loadAudio();
    return loadVideo();
  }

  function ensureSeries() {
    if (State.lib.seriesLoaded) return Promise.resolve();
    if (State.lib.seriesPromise) return State.lib.seriesPromise;
    // 书架索引可能很慢（整库扫描），不让它拖住绘本网格
    State.lib.seriesPromise = api("/api/books/series", { timeout: 90000 })
      .then(function (r) {
        State.lib.series = (r && r.series) || [];
        State.lib.seriesLoaded = true;
      })
      .catch(function () {
        State.lib.series = State.lib.series || [];
        State.lib.seriesLoaded = true; // 失败也不再反复触发整库扫描
      })
      .then(function () { State.lib.seriesPromise = null; });
    return State.lib.seriesPromise;
  }

  async function loadBooks(reset) {
    var body = $("#libBody");
    if (reset) {
      State.lib.offset = 0;
      State.lib.items = [];
      body.innerHTML = '<div class="book-grid">' + Array(8).join('<div class="skeleton" style="height:120px"></div>') + "</div>" +
        '<p class="note mt">正在索引 NAS 绘本，首次打开或刚刷新缓存时可能需要 1 分钟…</p>';
    }
    // 冷缓存时先让书架索引跑完（它会把全库扫描缓存喂热），避免两个整库扫描并发
    if (!State.lib.seriesLoaded) {
      await ensureSeries();
      if (State.libTab !== "book") return;
    }
    renderBookChips();
    try {
      var q = State.lib.q;
      var url = "/api/books?profile_id=" + encodeURIComponent(State.profile) +
        "&limit=12&offset=" + State.lib.offset +
        (State.lib.prefix ? "&prefix=" + encodeURIComponent(State.lib.prefix) : "") +
        (q ? "&q=" + encodeURIComponent(q) : "");
      var r = await api(url, { timeout: 90000 });
      var items = (r && r.items) || [];
      State.lib.matched = (r && r.matched) || 0;
      if (reset) State.lib.items = items; else State.lib.items = State.lib.items.concat(items);
      State.lib.offset = State.lib.items.length;
      renderBooks();
    } catch (e) {
      body.innerHTML = emptyBox("绘本列表加载失败", e.message);
    }
  }

  function renderBooks() {
    var body = $("#libBody");
    var items = State.lib.items;
    if (!items.length) {
      body.innerHTML = emptyBox("没有匹配的绘本", State.lib.q ? "换个关键词试试" : "书架为空或 NAS 未挂载");
      return;
    }
    var html = '<div class="book-grid">' + items.map(function (b) {
      var name = String(b.name || "").replace(/\.pdf$/i, "");
      var prog = b.progress_percent > 0
        ? '<div class="prog"><i style="width:' + Math.min(100, b.progress_percent) + '%"></i></div>'
        : "";
      var fileUrl = "/api/books/file?path=" + encodeURIComponent(b.path);
      return '<div class="book"><a class="cover" href="' + fileUrl + '" target="_blank" rel="noopener" title="打开 PDF">' +
        '<img loading="lazy" src="/api/books/cover?path=' + encodeURIComponent(b.path) + '&w=480" alt="">' +
        "</a>" +
        '<div class="meta"><b title="' + esc(name) + '">' + esc(name) + "</b>" +
        "<span>" + esc(folderOf(b.rel)) + " · " + sizeMB(b.size) +
        (b.progress_percent > 0 ? " · 已读 " + b.progress_percent + "%" : "") + "</span>" + prog + "</div></div>";
    }).join("") + "</div>";
    html += '<div class="btn-row mt"><span class="note">已显示 ' + items.length + " / " + State.lib.matched + " 本</span>" +
      (items.length < State.lib.matched ? '<button class="btn p" id="libMore">加载更多</button>' : "") + "</div>";
    body.innerHTML = html;
    $$("#libBody img").forEach(function (img) {
      img.onerror = function () {
        var p = document.createElement("span");
        p.className = "ph";
        p.textContent = "无封面";
        img.replaceWith(p);
      };
    });
    var more = $("#libMore");
    if (more) more.onclick = function () { more.disabled = true; loadBooks(false); };
  }

  async function loadAudio() {
    var body = $("#libBody");
    body.innerHTML = skel(5) + '<p class="note mt">正在扫描音频目录，首次打开或刚刷新缓存时可能需要 1 分钟…</p>';
    try {
      var q = $("#libSearch").value.trim();
      var r = await api("/api/audio/library?limit=40" + (q ? "&q=" + encodeURIComponent(q) : ""), { timeout: 90000 });
      var items = (r && r.items) || [];
      if (!items.length) {
        body.innerHTML = emptyBox("没有匹配的音频", "音频根目录为 NAS，若未挂载会返回空");
        return;
      }
      body.innerHTML = "<div>" + items.map(function (a) {
        return '<div class="audio-row"><div class="t"><b title="' + esc(a.name) + '">' + esc(a.name) + "</b>" +
          "<span>" + esc(folderOf(a.path)) + " · " + sizeMB(a.size) + "</span></div>" +
          '<button class="btn sm p" data-act="audition" data-path="' + esc(a.path) + '">试听</button></div>';
      }).join("") + '</div><p class="note mt">共 ' + ((r && r.matched) || items.length) + " 首，显示前 " + items.length + " 首。试听固定音量 25，下发到当前播放组。</p>";
    } catch (e) {
      body.innerHTML = emptyBox("音频库加载失败", e.message);
    }
  }

  async function loadVideo() {
    var body = $("#libBody");
    var vp = State.video.prefix || "";
    var vq = State.video.q || "";
    body.innerHTML = skel(4);
    try {
      var url = "/api/video/browse?prefix=" + encodeURIComponent(vp) + "&limit=400" +
        (vq ? "&q=" + encodeURIComponent(vq) : "");
      var r = await api(url, { timeout: 90000 });
      var items = (r && r.items) || [];
      var root = r && r.root;
      var parent = r && r.parent;
      var cur = r && r.prefix || "";

      // 面包屑 + 搜索
      var crumb = '<div class="lib-bar">' +
        '<button class="btn sm" data-vfolder="">全部视频库</button>' +
        (cur ? '<span class="note">/ ' + esc(cur.split("/").join(" / ")) + "</span>" : "") +
        '<div class="spacer"></div>' +
        '<input class="input" id="vidQ" placeholder="搜索文件夹 / 视频名…" style="width:200px">' +
        (vq ? '<button class="btn sm" id="vidClear">清除</button>' : "") +
        '<button class="btn sm p" id="vidGo">搜索</button></div>';

      var head = '<p class="note mt">' +
        (vq ? "搜索「" + esc(vq) + "」· " : "") +
        '视频由后端直接读取 NAS 本地目录，点击文件夹下钻、点击视频封面播放预览。无需外部媒体服务。</p>';

      if (!items.length) {
        body.innerHTML = crumb + head + emptyBox(
          vq ? "没有匹配的视频" : (root ? "未检测到视频库" : "此文件夹没有视频"),
          vq ? "换个关键词试试，或清除搜索" : (root ? "检查后端 VIDEO_ROOTS 与 NAS 挂载" : "换个文件夹试试"));
      } else {
        var html = crumb + head + '<div class="book-grid">' + items.map(function (it) {
          var isFolder = it.kind === "folder" || it.kind === "library";
          var coverPrefix = isFolder ? (it.prefix || "") : cur;
          var coverUrl = "/api/video/cover?prefix=" + encodeURIComponent(coverPrefix) + "&descend=1";
          var openAttr = isFolder
            ? 'data-vfolder="' + esc(it.prefix) + '"'
            : 'data-vplay="' + esc(it.path) + '"';
          var meta = isFolder
            ? (it.count || 0) + " 个视频 · 文件夹"
            : sizeMB(it.size) + " · 视频";
          var label = it.display || it.name;
          var cover = '<img loading="lazy" src="' + coverUrl + '" alt="">' +
            (isFolder ? "" : '<span class="vplay">▶</span>');
          return '<div class="book vcard" ' + openAttr + ' title="' + esc(label) + '">' +
            '<div class="cover">' + cover + "</div>" +
            '<div class="meta"><b>' + esc(label) + "</b><span>" + esc(meta) + "</span></div></div>";
        }).join("") + "</div>";
        html += '<p class="note mt">共 ' + ((r && r.matched) || items.length) + " 项" +
          (items.length < (r && r.matched) ? "，仅显示前 " + items.length : "") +
          (!root && parent !== undefined ? ' · <button class="btn sm" data-vfolder="' + esc(parent) + '">返回上一级</button>' : "") + "</p>";
        body.innerHTML = html;
      }

      // 封面加载失败时用占位符替代（保留播放角标）
      $$("#libBody .vcard .cover img").forEach(function (img) {
        img.onerror = function () {
          var wrap = img.parentNode;
          var p = document.createElement("span");
          p.className = "ph";
          p.textContent = wrap.querySelector(".vplay") ? "视频" : "无封面";
          img.replaceWith(p);
        };
      });
      var q = $("#vidQ"), go = $("#vidGo"), clear = $("#vidClear");
      if (q) q.value = vq;
      if (go) go.onclick = function () {
        State.video.q = (q.value || "").trim();
        loadVideo();
      };
      if (q) q.onkeydown = function (e) { if (e.key === "Enter" && go) go.click(); };
      if (clear) clear.onclick = function () { State.video.q = ""; loadVideo(); };
    } catch (e) {
      body.innerHTML = emptyBox("视频库加载失败", e.message);
    }
  }

  function openVideoPreview(path) {
    openModal(
      '<div class="modal-hd"><h3>视频预览</h3></div>' +
      '<p class="note">' + esc(path.split("/").pop()) + "</p>" +
      '<video class="vpreview" controls autoplay playsinline src="/api/video/stream?path=' +
      encodeURIComponent(path) + '"></video>' +
      '<div class="btn-row"><button class="btn" data-close>关闭</button></div>',
      null, true
    );
  }

  /* ---------------------------------------------------------------- 4. 学习记录 */

  async function loadRecords() {
    if (State.busy.records) return;
    State.busy.records = true;
    $("#rcStats").innerHTML = statCard("chart", "加载中", "—", "", "");
    try {
      var rep = await api("/api/stats/report?profile_id=" + encodeURIComponent(State.profile) + "&week_of=" + iso(new Date()));
      State.report = rep;
      var wk = rep.this_week, rv = rep.reviews, lib = rep.library;
      $("#rcStats").innerHTML = [
        statCard("flame", "连续学习", rep.streak.current, "天", "最佳 " + rep.streak.best + " 天 · 最近 " + esc(rep.streak.last_study_date || "—")),
        statCard("clock", "本周时长", wk.study_min, "分", "上周 " + rep.last_week.study_min + " 分"),
        statCard("check", "复习掌握率", rv.accuracy == null ? "—" : pct(rv.accuracy), "", "记得 " + rv.remember + " · 模糊 " + rv.fuzzy + " · 忘记 " + rv.forgot),
        statCard("book", "素材消耗", lib.overall.done, "/ " + lib.overall.total + " 项", "整体 " + pct(lib.overall.percent) + " · 剩 " + lib.overall.remaining + " 项")
      ].join("");

      $("#rcWeek").textContent = "本周 " + rep.week.start.slice(5) + " ~ " + rep.week.end.slice(5);
      var max = Math.max.apply(null, rep.daily.map(function (d) { return d.minutes; }).concat([1]));
      $("#rcBars").innerHTML = rep.daily.map(function (d) {
        var h = d.minutes > 0 ? Math.max(8, Math.round(d.minutes / max * 100)) : 0;
        return '<div class="col" title="' + d.date + " · " + d.minutes + " 分钟 · 完成 " + d.done + "/" + d.planned + '">' +
          '<span class="v">' + (d.minutes || "") + "</span>" +
          '<div class="bar' + (d.minutes ? "" : " empty") + '" style="height:' + (h || 4) + '%"></div>' +
          '<span class="day">' + esc(d.weekday) + (d.is_today ? "·今" : "") + "</span></div>";
      }).join("");

      $("#rcLibrary").innerHTML = '<div class="table-wrap"><table class="table"><thead><tr><th>类型</th><th>已完成 / 总数</th><th>进度</th></tr></thead><tbody>' +
        [["video", "视频"], ["audio", "音频"], ["document", "绘本"]].map(function (x) {
          var it = lib[x[0]] || { total: 0, done: 0 };
          var p = it.total ? Math.round(it.done * 100 / it.total) : 0;
          return "<tr><td>" + kindBadge(x[0]) + '</td><td class="num">' + it.done + " / " + it.total + "</td>" +
            '<td><div class="pbar"><i style="width:' + p + '%"></i></div></td></tr>';
        }).join("") + "</tbody></table></div>" +
        '<p class="note mt">整体完成 ' + pct(lib.overall.percent) + " · 共 " + lib.overall.total + " 项素材</p>";

      var adj = (rep.adjustments || []).slice(0, 10);
      $("#rcAdjMeta").textContent = adj.length ? "最近 " + adj.length + " 条" : "暂无调整";
      $("#rcAdjustments").innerHTML = adj.length
        ? '<div class="table-wrap"><table class="table"><thead><tr><th>时间</th><th>规则</th><th>对象</th><th>处理结果</th></tr></thead><tbody>' +
          adj.map(function (a) {
            return '<tr><td class="num">' + esc(a.at || (a.created_at || "").slice(5, 16)) + "</td>" +
              '<td><span class="badge st-defer">' + esc(a.summary || ((a.level ? a.level + " " : "") + (a.reason || ""))) + "</span></td>" +
              "<td>" + esc(a.object || a.task_title || ("任务 #" + a.task_id)) + "</td>" +
              "<td>顺延至 " + esc(a.to_date || "—") + "</td></tr>";
          }).join("") + "</tbody></table></div>"
        : emptyBox("本周没有系统调整", "容量顺延、机动日、自动延期都会记录在这里");
    } catch (e) {
      $("#rcStats").innerHTML = emptyBox("学习记录加载失败", e.message);
    } finally {
      State.busy.records = false;
    }
  }

  /* ---------------------------------------------------------------- 5. 儿童档案 */

  async function loadProfiles() {
    var list = $("#pfList");
    list.innerHTML = skel(3);
    try {
      var r = await api("/api/profiles");
      State.profiles = (r && r.profiles) || [];
      renderProfileSeg();
      renderSideProfile();
      renderNewColor();

      var sums = await Promise.all(State.profiles.map(function (p) {
        return api("/api/stats/summary?profile_id=" + encodeURIComponent(p.id)).catch(function () { return null; });
      }));

      list.innerHTML = '<div class="table-wrap"><table class="table"><thead><tr><th>档案</th><th>颜色</th><th>任务数</th><th class="row-actions">操作</th></tr></thead><tbody>' +
        State.profiles.map(function (p, i) {
          var s = sums[i] || {};
          var isCur = p.id === State.profile;
          var hue = PROFILE_HUES[p.color] != null ? PROFILE_HUES[p.color] : 262;
          var last = State.profiles.length <= 1;
          return '<tr><td><div class="title">' + esc(p.name) + "</div><div class=\"meta\">" + esc(p.id) +
            (isCur ? " · 当前使用" : "") + " · 建于 " + esc((p.created_at || "").slice(0, 10)) + "</div></td>" +
            '<td><span class="cdot" style="background:hsl(' + hue + ',62%,52%)"></span>' + esc(COLOR_LABEL[p.color] || p.color || "—") + "</td>" +
            '<td class="num">' + (s.tasks || 0) + " / 完成 " + (s.tasks_done || 0) + "</td>" +
            '<td class="row-actions">' +
            (isCur ? "" : '<button class="btn sm g" data-act="switch" data-id="' + esc(p.id) + '">切换</button>') +
            '<button class="btn sm p" data-act="rename" data-id="' + esc(p.id) + '">改名</button>' +
            '<button class="btn sm danger" data-act="remove" data-id="' + esc(p.id) + '"' +
            (last ? ' disabled title="至少保留一个档案"' : "") + ">删除</button>" +
            "</td></tr>";
        }).join("") + "</tbody></table></div>";
    } catch (e) {
      list.innerHTML = emptyBox("档案加载失败", e.message);
    }
  }

  var newColor = "amber";

  function colorChips(selected, idPrefix) {
    return COLOR_ORDER.map(function (c) {
      return '<span class="chip' + (c === selected ? " on" : "") + '" data-color="' + c + '" data-target="' + idPrefix + '">' +
        COLOR_LABEL[c] + "</span>";
    }).join("");
  }

  function renderNewColor() {
    $("#pfNewColor").innerHTML = colorChips(newColor, "new");
  }

  async function createProfile() {
    var name = $("#pfNewName").value.trim();
    if (!name) { toast("请填写档案名称", true); return; }
    var btn = $("#pfCreate");
    btn.disabled = true;
    try {
      await api("/api/profiles", { method: "POST", body: { name: name, color: newColor } });
      $("#pfNewName").value = "";
      toast("档案已创建：" + name);
      loadProfiles();
    } catch (e) {
      toast(e.message, true);
    } finally {
      btn.disabled = false;
    }
  }

  function openRename(p) {
    openModal(
      '<h4>修改档案</h4><div class="desc">改名只影响显示；颜色用于儿童端头像与标识。</div>' +
      '<div class="field"><label>档案名称</label><input id="mName" maxlength="20" value="' + esc(p.name) + '"></div>' +
      '<div class="field"><label>标识颜色</label><div class="chips" id="mColor">' + colorChips(p.color, "modal") + "</div></div>" +
      '<div class="btn-row"><button class="btn p" data-close="1">取消</button><button class="btn g" id="mSave">保存</button></div>',
      function (box) {
        var picked = p.color;
        $("#mColor", box).addEventListener("click", function (e) {
          var c = e.target.closest("[data-color]");
          if (!c) return;
          picked = c.dataset.color;
          $$("#mColor .chip", box).forEach(function (x) { x.classList.toggle("on", x === c); });
        });
        $("#mSave", box).onclick = async function () {
          var name = $("#mName", box).value.trim();
          if (!name) { toast("名称不能为空", true); return; }
          this.disabled = true;
          try {
            await api("/api/profiles/" + encodeURIComponent(p.id), { method: "PATCH", body: { name: name, color: picked } });
            closeModal();
            toast("已保存");
            loadProfiles();
          } catch (err) {
            toast(err.message, true);
            this.disabled = false;
          }
        };
      }
    );
  }

  function openRemove(p) {
    openModal(
      "<h4>删除档案</h4><div class=\"desc\">将一并删除该档案的课表、任务、复习与学习记录，<b>不可恢复</b>。请输入档案名 <b>" +
      esc(p.name) + "</b> 确认。</div>" +
      '<div class="field"><label>确认名称</label><input id="mConfirm" placeholder="' + esc(p.name) + '"></div>' +
      '<div class="btn-row"><button class="btn p" data-close="1">取消</button><button class="btn danger" id="mDel" disabled>删除档案</button></div>',
      function (box) {
        var input = $("#mConfirm", box), btn = $("#mDel", box);
        input.oninput = function () { btn.disabled = input.value.trim() !== p.name; };
        btn.onclick = async function () {
          btn.disabled = true;
          try {
            await api("/api/profiles/" + encodeURIComponent(p.id) + "?confirm=" + encodeURIComponent(p.name), { method: "DELETE" });
            closeModal();
            toast("档案已删除");
            if (p.id === State.profile) {
              localStorage.removeItem(PROFILE_KEY);
              setTimeout(function () { location.reload(); }, 400);
              return;
            }
            loadProfiles();
          } catch (e) {
            toast(e.message, true);
            btn.disabled = false;
          }
        };
      }
    );
  }

  /* ---------------------------------------------------------------- 6. 音箱与播报 */

  async function loadSpeakers() {
    // 先拿设备，播报的音箱下拉依赖它
    await loadSpeakerDevices();
    await Promise.all([loadBroadcast(), loadQueue()]);
    loadPlayerStatus();
    if (!State.player.timer) State.player.timer = setInterval(loadPlayerStatus, 6000);
  }

  async function loadSpeakerDevices() {
    var box = $("#spDevices");
    box.innerHTML = skel(3);
    try {
      var r = await api("/api/speakers", { timeout: 12000 });
      var devices = (r && r.devices) || [];
      State.devices = devices;
      updateVolTargets();
      if (!devices.length) {
        box.innerHTML = emptyBox("没有探测到音箱", "xiaomusic 不可达或本机调试已关闭探测（XIAOMUSIC_DISABLE=1）");
        return;
      }
      box.innerHTML = devices.map(function (d) {
        var on = d.selected;
        var sub = (on ? "已加入播放组" : "未加入播放组") + (d.online === false ? " · 离线" : "");
        return '<div class="row-line"><div class="info"><b>' + esc(d.name || d.device_id) + "</b><span>" +
          esc(sub) + "</span></div>" +
          '<div class="switch' + (on ? " on" : "") + '" data-dev="' + esc(d.device_id) + '"><i></i></div>' +
          '<button class="btn sm" data-act="rename-dev" data-id="' + esc(d.device_id) + '">改名</button>' +
          '<button class="btn sm p" data-act="audition-dev" data-id="' + esc(d.device_id) + '">试听</button></div>';
      }).join("");
    } catch (e) {
      box.innerHTML = emptyBox("音箱列表读取失败", e.message);
    }
  }

  function openRenameSpeaker(d) {
    openModal(
      "<h4>重命名音箱</h4><div class=\"desc\">起一个自己看得懂的名字，保存在后端；留空则恢复设备默认名「" +
      esc(d.default_name || d.name || d.device_id) + "」。</div>" +
      '<div class="field"><label>显示名称</label><input id="devName" maxlength="40" placeholder="' +
      esc(d.default_name || d.name || d.device_id) + '" value="' + esc(d.name || "") + '"></div>' +
      '<div class="btn-row"><button class="btn" data-close="1">取消</button>' +
      '<button class="btn p" id="devRename">保存</button></div>',
      function (box) {
        var input = $("#devName", box), btn = $("#devRename", box);
        input.focus();
        input.select();
        btn.onclick = async function () {
          btn.disabled = true;
          try {
            await api("/api/speakers/rename", {
              method: "POST",
              body: { device_id: d.device_id, name: input.value.trim() }
            });
            closeModal();
            toast("音箱名称已保存");
            await loadSpeakerDevices();
            loadBroadcast();
            loadPlayerStatus();
          } catch (e) {
            toast(e.message, true);
          } finally {
            btn.disabled = false;
          }
        };
      }
    );
  }

  async function loadBroadcast() {
    try {
      var b = await api("/api/broadcast");
      State.broadcast = b;
      $("#bcSwitch").classList.toggle("on", !!b.enabled);
      $("#bcTime").value = b.time || "07:30";
      $("#bcVolume").value = b.volume != null ? b.volume : 40;
      $("#bcTemplate").value = b.template || "";
      $("#bcProfile").innerHTML = State.profiles.map(function (p) {
        return '<option value="' + esc(p.id) + '"' + (p.id === b.profile ? " selected" : "") + ">" + esc(p.name) + "</option>";
      }).join("") || '<option value="">无档案</option>';
      var devs = State.devices || [];
      $("#bcSpeaker").innerHTML = '<option value="">跟随播放组</option>' + devs.map(function (d) {
        return '<option value="' + esc(d.device_id) + '"' + (d.device_id === b.speaker ? " selected" : "") + ">" +
          esc(d.name || d.device_id) + "</option>";
      }).join("");
      var meta = [];
      if (b.last_date) meta.push("上次播报 " + b.last_date);
      if (b.last_error) meta.push("错误：" + b.last_error);
      if (b.last_text) meta.push("上次文案：" + b.last_text);
      $("#bcStatus").textContent = meta.join(" · ") || "尚无播报记录。";
      $("#bcText").textContent = b.today_text || "（今日无可播报文案）";
    } catch (e) {
      $("#bcStatus").textContent = "播报设置读取失败：" + e.message;
    }
  }

  async function saveBroadcast() {
    var body = {
      enabled: $("#bcSwitch").classList.contains("on"),
      time: $("#bcTime").value || "07:30",
      profile: $("#bcProfile").value,
      speaker: $("#bcSpeaker").value,
      volume: Number($("#bcVolume").value || 40),
      template: $("#bcTemplate").value
    };
    var btn = $("#bcSave");
    btn.disabled = true;
    try {
      await api("/api/broadcast/config", { method: "POST", body: body });
      toast("播报设置已保存");
      loadBroadcast();
    } catch (e) {
      toast(e.message, true);
    } finally {
      btn.disabled = false;
    }
  }

  async function previewBroadcast() {
    var btn = $("#bcPreview");
    btn.disabled = true;
    $("#bcStatus").textContent = "正在下发试播…";
    try {
      var r = await api("/api/broadcast/preview", {
        method: "POST",
        body: {
          profile: $("#bcProfile").value,
          volume: Number($("#bcVolume").value || 40),
          speaker: $("#bcSpeaker").value || null
        },
        timeout: 30000
      });
      $("#bcStatus").textContent = "已试播一次";
      if (r && r.text) $("#bcText").textContent = r.text;
      toast("已试播一次");
    } catch (e) {
      $("#bcStatus").textContent = "试播失败：" + e.message;
      toast(e.message, true);
    } finally {
      btn.disabled = false;
    }
  }

  async function loadQueue() {
    var box = $("#spQueue");
    box.innerHTML = skel(3);
    var day = iso(new Date());
    try {
      var r = await api("/api/speaker/queue?profile_id=" + encodeURIComponent(State.profile) + "&date=" + day);
      var items = (r && r.items) || [];
      State.player.queue = items;
      if (State.player.index >= items.length) State.player.index = -1;
      $("#qMeta").textContent = day + " · 自动 " + (r.auto_count || 0) + " / 手动 " + (r.manual_count || 0);
      box.innerHTML = items.length
        ? '<div class="table-wrap"><table class="table queue-table"><thead><tr><th>曲目 / 任务</th><th>来源</th><th>时长</th><th class="row-actions">操作</th></tr></thead><tbody>' +
          items.map(function (q, i) {
            return '<tr' + (i === State.player.index ? ' class="is-current"' : "") + '><td><div class="title" title="' + esc(q.title) + '">' + esc(q.title) + '</div><div class="meta" title="' + esc(folderOf(q.path)) + '">' + esc(folderOf(q.path)) + "</div></td>" +
              "<td>" + (q.source === "manual" ? "手动添加" : '<span class="badge st-skip">课表</span>') + "</td>" +
              '<td class="num">' + (q.duration_min ? q.duration_min + " 分" : "—") + "</td>" +
              '<td class="row-actions"><button class="btn sm p" data-act="q-play" data-index="' + i + '">播放</button>' + (q.locked
                ? ' <span class="note">锁定</span>'
                : ' <button class="btn sm" data-act="q-remove" data-key="' + esc(q.key) + '">移除</button>') +
              "</td></tr>";
          }).join("") + "</tbody></table></div>"
        : emptyBox("队列为空", "今天没有音频任务，或手动队列已清空");
      renderPlayerTrack();
    } catch (e) {
      box.innerHTML = emptyBox("播放队列读取失败", e.message);
    }
  }

  /* ---------- 播放控制（暂停/继续/停止/音量，暂停继续走 xiaomusic） */

  function renderPlayerTrack() {
    var q = State.player.queue, i = State.player.index, it = q[i];
    if (!$("#plTrack")) return;
    $("#plTrack").textContent = it ? it.title : "未在播放";
    $("#plMeta").textContent = it
      ? "第 " + (i + 1) + " / " + q.length + " 首 · " + folderOf(it.path)
      : "从下方队列选择一首，或点「播放队列」从第一首开始";
  }

  function deviceState(d) {
    if (!d || !d.ok) return ["不可达", "st-skip"];
    var s = (d.status && d.status.data) || {};
    if (s.is_playing) return ["播放中", "st-done"];
    if (String(s.state || "").indexOf("paused") >= 0) return ["已暂停", "st-defer"];
    return ["空闲", "st-skip"];
  }

  async function loadPlayerStatus() {
    if (!$("#plStatus") || State.player.statusBusy) return;
    State.player.statusBusy = true;
    try {
      var r = await api("/api/speaker/status", { timeout: 12000 });
      var ds = (r && r.devices) || [];
      $("#plChips").innerHTML = ds.map(function (d) {
        var st = deviceState(d);
        return '<span class="badge ' + st[1] + '">' + esc(d.name || d.device_id) + " · " + st[0] + "</span>";
      }).join("");
      var playing = ds.filter(function (d) { return deviceState(d)[0] === "播放中"; }).length;
      $("#plStatus").textContent = ds.length ? (playing ? playing + " 台播放中" : "当前空闲") : "未选择音箱";
      var first = ds.filter(function (d) { return d.ok && d.status && d.status.data; })[0];
      var vol = first && first.status.data.volume;
      if (vol != null && document.activeElement !== $("#plVolume")) {
        $("#plVolume").value = vol;
        $("#plVolLabel").textContent = vol;
      }
    } catch (e) {
      $("#plStatus").textContent = "状态读取失败：" + e.message;
    } finally {
      State.player.statusBusy = false;
    }
  }

  async function playQueueIndex(i) {
    var q = State.player.queue;
    if (!q.length) { toast("今日队列为空，先从音频库添加", true); return; }
    if (i == null || i < 0 || i >= q.length) i = 0;
    State.player.index = i;
    renderPlayerTrack();
    var btn = $("#plPlay");
    btn.disabled = true;
    try {
      await api("/api/speaker/play-path", {
        method: "POST", timeout: 20000,
        body: { path: q[i].path, volume: Number($("#plVolume").value || 40) }
      });
      toast("已播放：" + q[i].title);
      $$("#spQueue tbody tr").forEach(function (tr, idx) { tr.classList.toggle("is-current", idx === i); });
      loadPlayerStatus();
    } catch (e) {
      toast("播放失败：" + e.message, true);
    } finally {
      btn.disabled = false;
    }
  }

  async function playerControl(action, label) {
    var ids = ["#plPause", "#plResume", "#plStop"];
    ids.forEach(function (s) { $(s).disabled = true; });
    /* 记录用户当前期望音量：resume 会恢复设备暂停前的旧音量，下发后要重新应用 */
    var keepVol = Number($("#plVolume").value || 40);
    try {
      var r = await api("/api/speaker/" + action, { method: "POST", body: {}, timeout: 20000 });
      if (action === "resume") {
        /* xiaomusic pause/resume 会把设备音量恢复成暂停前的值，
           所以继续成功后立刻把用户设定的音量重新下发，避免"应用音量后又回退" */
        await api("/api/speaker/volume", {
          method: "POST", body: { volume: keepVol }, timeout: 20000
        });
        $("#plVolume").value = keepVol;
        $("#plVolLabel").textContent = keepVol;
      }
      var bad = (r && r.devices || []).filter(function (x) { return !x.ok; });
      toast(bad.length ? label + "部分失败：" + bad[0].error : label + "已下发");
      loadPlayerStatus();
    } catch (e) {
      toast(label + "失败：" + e.message, true);
    } finally {
      ids.forEach(function (s) { $(s).disabled = false; });
    }
  }

  /* 音量按钮作用域：始终是当前「播放音箱」里已勾选（已加入播放组）的音箱。
     后端 /api/speaker/volume 不传 device_ids 时会读 speaker_selected_ids，即此勾选组。 */
  function selectedSpeakerIds() {
    var ids = ((State.devices || []).filter(function (d) { return d.selected; })
      .map(function (d) { return d.device_id; }));
    /* 后端已保存播放组但本页尚未加载设备时，退回空数组让后端用自己的默认组 */
    return ids;
  }

  function updateVolTargets() {
    var el = $("#plVolTargets");
    if (!el) return;
    var picked = (State.devices || []).filter(function (d) { return d.selected; });
    if (!picked.length) {
      el.textContent = "音量应用到：未选择音箱（请先在上方「播放音箱」勾选）";
      return;
    }
    el.textContent = "音量应用到：" + picked.map(function (d) {
      return d.name || d.default_name || d.device_id;
    }).join("、");
  }

  async function applyPlayVolume() {
    var v = Number($("#plVolume").value || 0), btn = $("#plVolApply");
    btn.disabled = true;
    try {
      var ids = selectedSpeakerIds();
      var body = { volume: v };
      if (ids.length) body.device_ids = ids;
      var r = await api("/api/speaker/volume", { method: "POST", body: body, timeout: 20000 });
      $("#plVolLabel").textContent = v;
      var names = (r && r.device_ids || []).map(function (did) {
        var d = (State.devices || []).filter(function (x) { return x.device_id === did; })[0];
        return d ? (d.name || d.default_name || d.device_id) : did;
      });
      toast("音量已设为 " + v + (names.length ? "，已下发到：" + names.join("、") : ""));
      updateVolTargets();
    } catch (e) {
      toast("音量设置失败：" + e.message, true);
    } finally {
      btn.disabled = false;
    }
  }

  /* ---------- 音频库文件夹浏览弹窗 ---------- */

  var FOLDER_ICON = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/></svg>';

  function openQueueAdd() {
    State.audioBrowse = { prefix: "", q: "", added: {} };
    openModal(
      "<h4>从音频库添加</h4><div class=\"desc\">按 NAS 文件夹逐层浏览，点文件加入今日队列；也可输入关键词全库搜索。</div>" +
      '<div class="lib-bar"><input class="input" id="qQ" placeholder="输入关键词全库搜索" style="flex:1;min-width:180px">' +
      '<button class="btn p" id="qGo">搜索</button><button class="btn" id="qTree">目录浏览</button></div>' +
      '<div class="crumb" id="qCrumb"></div>' +
      '<div class="dir-tools"><span class="note" id="qCount"></span><button class="btn sm g" id="qAddAll">添加本目录全部</button></div>' +
      '<div class="dir-scroll" id="qList"><p class="note">读取目录中…</p></div>' +
      '<div class="btn-row"><span class="note" id="qAdded" style="margin-right:auto">已加入 0 首</span>' +
      '<button class="btn p" data-close="1">完成</button></div>',
      function (box) {
        var browse = State.audioBrowse;
        var added = browse.added;
        var list = $("#qList", box);

        function updateAdded() { $("#qAdded", box).textContent = "已加入 " + Object.keys(added).length + " 首"; }

        function renderCrumb() {
          var parts = browse.prefix ? browse.prefix.split("/") : [];
          var html = '<button data-pref="">音频库</button>';
          parts.forEach(function (p, i) {
            html += '<span class="sep">›</span>';
            html += i === parts.length - 1
              ? "<b>" + esc(p) + "</b>"
              : '<button data-pref="' + esc(parts.slice(0, i + 1).join("/")) + '">' + esc(p) + "</button>";
          });
          $("#qCrumb", box).innerHTML = html;
        }

        function fileHTML(a) {
          var picked = !!added[a.path];
          return '<li data-path="' + esc(a.path) + '" data-title="' + esc(a.name) + '"' + (picked ? ' class="picked"' : "") + ">" +
            esc(a.name) + "<span>" + esc(folderOf(a.path)) + " · " + sizeMB(a.size) + "</span></li>";
        }

        async function addFile(path, title, li) {
          if (added[path]) return;
          if (li) li.style.opacity = ".5";
          try {
            var r = await api("/api/speaker/queue/add", {
              method: "POST", timeout: 20000,
              body: { profile_id: State.profile, date: iso(new Date()), path: path, title: title }
            });
            added[path] = true;
            if (li) { li.classList.add("picked"); li.style.opacity = ""; }
            updateAdded();
            loadQueue();
            if (r && r.reason) toast(r.reason);
          } catch (err) {
            toast(err.message, true);
            if (li) li.style.opacity = "";
          }
        }

        async function browseDir() {
          browse.q = "";
          $("#qQ", box).value = "";
          renderCrumb();
          $("#qAddAll", box).style.display = "";
          list.innerHTML = '<p class="note">读取目录中…首次扫描 NAS 可能要 1 分钟。</p>';
          try {
            var pref = browse.prefix;
            var rs = await Promise.allSettled([
              api("/api/audio/folders?prefix=" + encodeURIComponent(pref) + "&limit=300", { timeout: 90000 }),
              api("/api/audio/library?prefix=" + encodeURIComponent(pref) + "&direct=1&limit=400", { timeout: 90000 })
            ]);
            var dirs = rs[0].status === "fulfilled" ? (rs[0].value.items || []) : [];
            var files = rs[1].status === "fulfilled" ? (rs[1].value.items || []) : [];
            if (rs[1].status !== "fulfilled") {
              toast("目录文件读取失败：" + (rs[1].reason && rs[1].reason.message), true);
            }
            $("#qCount", box).textContent = "本目录 " + files.length + " 首音频 · " + dirs.length + " 个子目录";
            var html = dirs.map(function (d) {
              return '<div class="folder-row" data-pref="' + esc(d.prefix) + '"><span class="fi">' + FOLDER_ICON + "</span>" +
                '<span class="fx"><b>' + esc(d.name) + "</b><span>" + d.count + " 首 · " + d.subdirs + " 个子目录</span></span>" +
                '<span class="note">进入 ›</span></div>';
            }).join("");
            html += files.length
              ? '<ul class="pick">' + files.map(fileHTML).join("") + "</ul>"
              : (dirs.length ? '<p class="note">本目录没有直属音频，请进入子目录。</p>' : emptyBox("空目录", "这个位置没有音频或子目录"));
            list.innerHTML = html;
          } catch (e) {
            list.innerHTML = emptyBox("目录读取失败", e.message);
          }
        }

        async function search() {
          var q = $("#qQ", box).value.trim();
          if (!q) { browseDir(); return; }
          browse.q = q;
          $("#qCrumb", box).innerHTML = '<b>全库搜索：' + esc(q) + "</b>";
          $("#qAddAll", box).style.display = "none";
          list.innerHTML = '<p class="note">搜索中…首次扫描 NAS 可能要 1 分钟。</p>';
          try {
            var r = await api("/api/audio/library?limit=60&q=" + encodeURIComponent(q), { timeout: 90000 });
            var items = (r && r.items) || [];
            $("#qCount", box).textContent = "找到 " + (r && r.matched != null ? r.matched : items.length) + " 首";
            list.innerHTML = items.length
              ? '<ul class="pick">' + items.map(fileHTML).join("") + "</ul>"
              : emptyBox("没有结果", "换个关键词试试");
          } catch (e) {
            list.innerHTML = emptyBox("搜索失败", e.message);
          }
        }

        $("#qGo", box).onclick = search;
        $("#qQ", box).onkeydown = function (e) { if (e.key === "Enter") search(); };
        $("#qTree", box).onclick = browseDir;
        $("#qCrumb", box).addEventListener("click", function (e) {
          var b = e.target.closest("button[data-pref]");
          if (!b) return;
          browse.prefix = b.dataset.pref;
          browseDir();
        });
        list.addEventListener("click", async function (e) {
          var folder = e.target.closest(".folder-row[data-pref]");
          if (folder) {
            browse.prefix = folder.dataset.pref;
            browseDir();
            return;
          }
          var li = e.target.closest("li[data-path]");
          if (li) await addFile(li.dataset.path, li.dataset.title, li);
        });
        $("#qAddAll", box).onclick = async function () {
          var files = $$("li[data-path]", list).filter(function (li) { return !added[li.dataset.path]; });
          if (!files.length) { toast("本目录音频都已加入"); return; }
          if (files.length > 20 && !confirm("本目录还有 " + files.length + " 首未加入，确定全部加入？")) return;
          var btn = this;
          btn.disabled = true;
          for (var i = 0; i < files.length; i++) {
            await addFile(files[i].dataset.path, files[i].dataset.title, files[i]);
          }
          btn.disabled = false;
        };
        updateAdded();
        browseDir();
      },
      true
    );
  }

  /* ---------------------------------------------------------------- 7. 系统与服务 */

  async function loadSystem() {
    var box = $("#syCards");
    box.innerHTML = skel(4);
    try {
      var r = await Promise.allSettled([
        api("/api/admin/health"),
        api("/api/media/status", { timeout: 12000 }),
        api("/api/stats/summary?profile_id=" + encodeURIComponent(State.profile))
      ]);
      var h = r[0].status === "fulfilled" ? r[0].value : null;
      var jf = r[1].status === "fulfilled" ? r[1].value : { ok: false, error: r[1].reason && r[1].reason.message };
      var s = r[2].status === "fulfilled" ? r[2].value : null;
      box.innerHTML = [
        '<div class="card"><h3>后端服务</h3><div class="row-line"><div class="info"><b>' +
          (h && h.ok ? "运行正常" : "无响应") + "</b><span>/api/admin/health · " + esc((h && h.service) || "mvp-backend") + " v" + esc((h && h.version) || "?") + "</span></div>" +
          '<span class="badge ' + (h && h.ok ? "st-done\">在线" : "st-skip\">离线") + "</span></div>" +
          '<p class="note">SQLite 本地库 · 档案任务 ' + (s ? s.tasks : "—") + " 条 · 复习 " + (s ? s.reviews : "—") + " 条</p></div>",
        '<div class="card"><h3>本地媒体服务</h3><div class="row-line"><div class="info"><b>' +
          (jf && jf.ok ? "正常" : "异常") + "</b><span>/api/media/status</span></div>" +
          '<span class="badge ' + (jf && jf.ok ? "st-done\">正常" : "st-skip\">异常") + "</span></div>" +
          '<p class="note">' + esc((jf && uniq(jf.roots || []).join("、")) || "视频文件由本地目录直接提供流式播放。") + "</p></div>",
        '<div class="card"><h3>数据备份</h3><div class="row-line"><div class="info"><b>SQLite 快照</b><span>data/backups · 保留最近 14 份</span></div>' +
          '<button class="btn sm p" id="syBackup">备份 DB</button></div>' +
          '<p class="note" id="syBackupMsg">' + esc(State.lastBackup ? "上次：" + State.lastBackup : "尚未在本次会话中备份") + "</p></div>"
      ].join("");
      var b = $("#syBackup");
      if (b) b.onclick = doBackup;
    } catch (e) {
      box.innerHTML = emptyBox("系统状态读取失败", e.message);
    }
    loadMediaPathsForm();
  }

  async function loadMediaPathsForm() {
    var form = $("#mpForm");
    if (!form) return;
    try {
      var r = await api("/api/admin/media-paths", { timeout: 12000 });
      var primary = r.primary || {};
      var custom = r.custom || {};
      var labels = r.labels || {};
      var fields = [
        ["media_root", "媒体根（其余目录都挂在它下面）"],
        ["learn_video", "1. 学习视频 · 课表播放 / 封面抽帧"],
        ["learn_audio", "2. 学习音频 · 课表音频"],
        ["learn_book", "3. 学习绘本 · PDF 阅读"],
        ["extra_video", "4. 课外视频 · TV 文件夹浏览"]
      ];
      form.innerHTML = '<div class="form-grid">' + fields.map(function (f) {
        var k = f[0];
        return '<div class="field"><label>' + esc(f[1]) +
          (custom[k] ? ' <span class="badge st-done">已自定义</span>' : "") +
          '</label><input class="input" style="width:100%" id="mp_' + k +
          '" value="' + esc(primary[k] || "") + '" spellcheck="false" /></div>';
      }).join("") + "</div>";
      var msg = $("#mpMsg");
      if (msg) msg.textContent = "当前配置来自 " +
        Object.keys(custom).filter(function (k) { return custom[k]; }).length + " 项自定义，其余为环境变量默认值。";
    } catch (e) {
      form.innerHTML = '<p class="note">路径配置读取失败：' + esc(e.message) + "</p>";
    }
  }

  async function saveMediaPaths() {
    var btn = $("#mpSave");
    if (!btn) return;
    var body = {};
    ["media_root", "learn_video", "learn_audio", "learn_book", "extra_video"].forEach(function (k) {
      var el = $("#mp_" + k);
      if (el && el.value.trim()) body[k] = el.value.trim();
    });
    if (!Object.keys(body).length) { toast("请至少填写一项路径", true); return; }
    btn.disabled = true;
    try {
      var r = await api("/api/admin/media-paths", {
        method: "POST", body: JSON.stringify(body), timeout: 20000
      });
      toast("路径已保存并生效");
      var msg = $("#mpMsg");
      if (msg && r.applied) msg.textContent = "已生效：" +
        Object.keys(r.applied).map(function (k) { return r.applied[k].length + "个"; }).join(" / ");
      loadSystem();
    } catch (e) {
      toast(e.status === 404 || e.status === 405 ? "后端还没加载路径接口，重启服务后可用" : "保存失败：" + e.message, true);
    } finally {
      btn.disabled = false;
    }
  }

  async function doBackup() {
    var btn = $("#syBackup");
    btn.disabled = true;
    try {
      var r = await api("/api/admin/backup", { method: "POST", timeout: 30000 });
      State.lastBackup = r.path + " · " + sizeMB(r.size) + " · 共 " + r.kept + " 份";
      $("#syBackupMsg").textContent = "上次：" + State.lastBackup;
      toast("数据库已备份");
    } catch (e) {
      toast(e.status === 404 || e.status === 405 ? "后端还没加载备份接口，重启服务后可用" : "备份失败：" + e.message, true);
    } finally {
      btn.disabled = false;
    }
  }

  async function recalcToday() {
    var btn = $("#syRecalc") || $("#planRecalc");
    if (btn) btn.disabled = true;
    try {
      var r = await api("/api/plan/recalculate?profile_id=" + encodeURIComponent(State.profile) + "&date=" + iso(new Date()), {
        method: "POST", timeout: 30000
      });
      toast("已重排逾期与超量任务" + (r && r.items ? "：今日 " + r.items.length + " 项" : ""));
      State.calDays = {};
      if (State.view === "plan") loadPlan();
      if (State.view === "overview") loadOverview();
    } catch (e) {
      toast(e.message, true);
    } finally {
      if (btn) btn.disabled = false;
    }
  }

  async function clearCache() {
    var btn = $("#syCache");
    btn.disabled = true;
    try {
      var r = await api("/api/admin/cache/clear?covers=1", { method: "POST", timeout: 30000 });
      toast("缓存已刷新" + (r && r.cleared ? "：" + r.cleared.join("、") : ""));
      State.lib.seriesLoaded = false;
    } catch (e) {
      toast(e.status === 404 || e.status === 405 ? "后端还没加载缓存接口，重启服务后可用" : e.message, true);
    } finally {
      btn.disabled = false;
    }
  }

  /* ---------------------------------------------------------------- 小爱音乐（内化管控） */

  var Xm = { devices: [], did: "", qrTimer: null, loginUrl: "", statusUrl: "",
    devicesAt: 0, songHint: true };

  function xmApi(path, opts) {
    return api("/api/xm/" + path, opts);
  }

  async function loadXm() {
    await xmLoadStatus();
    // 曲库默认不拉全量（上万首约 1.4MB，是进页面卡顿的主因），改为按需搜索
    var songBox = $("#xmSongs");
    if (songBox && Xm.songHint) {
      songBox.innerHTML = emptyBox("曲库按需加载", "在下方输入歌名关键词点「搜索」；点「全部」才加载完整曲库");
    }
    var tasks = [xmLoadPlaying(), xmLoadLists()];
    if (Xm.login && Xm.login.logged_in) {
      tasks.push(xmLoadDevices());
    } else {
      var box = $("#xmDevices");
      if (box) box.innerHTML = emptyBox("未登录米家", "请先扫码；未登录时不探测设备，避免触发小米风控");
    }
    await Promise.allSettled(tasks);
  }

  async function xmLoadStatus() {
    var box = $("#xmLoginState"), hint = $("#xmLoginHint");
    if (!box) return;
    try {
      var r = await Promise.allSettled([
        xmApi("loginstatus", { timeout: 8000 }),
        xmApi("getversion", { timeout: 8000 })
      ]);
      var st = r[0].status === "fulfilled" ? r[0].value : null;
      var v = r[1].status === "fulfilled" ? r[1].value : null;
      var ver = (v && v.version) ? "内核 " + v.version : "内核 —";
      Xm.login = st;
      if (st && st.logged_in) {
        box.textContent = "米家已登录";
        hint.textContent = ver + " · 设备凭证有效";
      } else if (st && st.has_pass_token && !st.has_token_file) {
        box.textContent = "登录凭证失效";
        hint.textContent = ver + " · 请重新扫码";
      } else {
        box.textContent = "未登录米家";
        hint.textContent = ver + " · 请扫码绑定";
      }
    } catch (e) {
      box.textContent = "状态读取失败";
      hint.textContent = esc(e.message || "无法读取米家登录状态");
    }
  }

  async function xmLoadDevices(force) {
    var box = $("#xmDevices");
    if (!box) return;
    // device_list 需连小米服务器约 3.6s，60 秒内复用缓存，避免频繁卡顿
    var fresh = Xm.devices.length && (Date.now() - Xm.devicesAt < 60000);
    if (fresh && !force) {
      renderXmDevices();
      return;
    }
    try {
      var st = await xmApi("loginstatus", { timeout: 8000 });
      if (!st || !st.logged_in) {
        Xm.devices = [];
        box.innerHTML = emptyBox("未登录米家", "请先扫码；未登录时不探测设备，避免触发小米风控");
        return;
      }
      var r = await xmApi("device_list", { timeout: 10000 });
      var list = (r && r.devices) || [];
      Xm.devices = list;
      Xm.devicesAt = Date.now();
      if (!list.length) {
        box.innerHTML = emptyBox("未发现设备", "请先扫码登录米家账号，或确认音箱在线");
        return;
      }
      renderXmDevices();
      return;
    } catch (e) {
      box.innerHTML = emptyBox("设备读取失败", e.message || "");
    }
  }

  function renderXmDevices() {
    var box = $("#xmDevices");
    if (!box) return;
    var list = Xm.devices || [];
    try {
      box.innerHTML = list.map(function (d) {
        var did = esc(d.device_id || d.did || "");
        var name = esc(d.name || d.alias || d.device_id || "未命名音箱");
        var hw = esc(d.hardware || "");
        var on = d.presence === "online" || d.online;
        return '<div class="row-line"><div class="info"><b>' + name + '</b><span>' +
          (hw ? hw + " · " : "") + did + " · " + (on ? "在线" : "状态未知") + "</span></div>" +
          '<button class="btn sm ' + (Xm.did === d.device_id ? "p" : "g") + '" data-xmdev="' + did + '">' +
          (Xm.did === d.device_id ? "已选" : "选择") + "</button></div>";
      }).join("");
      var sel = $("#xmDid");
      if (sel && !sel.value && Xm.devices.length) sel.value = Xm.devices[0].device_id || "";
    } catch (e) {
      box.innerHTML = emptyBox("设备读取失败", e.message || "");
    }
  }

  async function xmLoadPlaying() {
    var box = $("#xmPlaying");
    if (!box) return;
    try {
      var did = ($("#xmDid") && $("#xmDid").value || "").trim();
      var r = await xmApi("playingmusic" + (did ? "?did=" + encodeURIComponent(did) : ""), { timeout: 8000 });
      if (!r || r.ret !== "OK") { box.textContent = "状态不可用"; return; }
      box.textContent = r.is_playing ? "正在播放" : "空闲";
      var track = $("#xmTrack"), meta = $("#xmTrackMeta");
      if (track) track.textContent = r.cur_music || "未在播放";
      if (meta) meta.textContent = (r.cur_playlist ? "歌单：" + r.cur_playlist + " · " : "") +
        (r.duration ? Math.round((r.offset || 0)) + "s / " + Math.round(r.duration) + "s" : "");
    } catch (e) {
      box.textContent = "状态读取失败";
    }
  }

  async function xmLoadSongs(kw) {
    var box = $("#xmSongs");
    if (!box) return;
    try {
      var path = "musiclist";
      if (kw) path = "searchmusic?name=" + encodeURIComponent(kw);
      var r = await xmApi(path, { timeout: 15000 });
      var songs = [];
      if (Array.isArray(r)) {
        songs = r;
      } else if (r && Array.isArray(r.music_list)) {
        songs = r.music_list;
      } else if (r && typeof r === "object") {
        // musiclist 返回 {歌单名: [歌曲...], ...}，合并各列表并去重
        var seen = {};
        Object.keys(r).forEach(function (k) {
          if (!Array.isArray(r[k])) return;
          r[k].forEach(function (s) {
            var nm = typeof s === "string" ? s : (s && s.name) || "";
            if (nm && !seen[nm]) { seen[nm] = 1; songs.push(s); }
          });
        });
      }
      Xm.songHint = false;
      if (!songs.length) { box.innerHTML = emptyBox("没有匹配歌曲", "换个关键词试试"); return; }
      box.innerHTML = '<div class="note">共 ' + songs.length + ' 首，显示前 200 首</div>' +
        songs.slice(0, 200).map(function (s) {
          var name = typeof s === "string" ? s : (s.name || "");
          return '<div class="row-line"><div class="info"><b>' + esc(name) + '</b></div>' +
            '<button class="btn sm g" data-xmsong="' + esc(name) + '">播放</button></div>';
        }).join("");
    } catch (e) {
      box.innerHTML = emptyBox("曲库读取失败", e.message || "");
    }
  }

  async function xmLoadLists() {
    var box = $("#xmLists");
    if (!box) return;
    try {
      var r = await xmApi("playlistnames", { timeout: 8000 });
      var names = (r && r.names) || [];
      if (!names.length) { box.innerHTML = emptyBox("暂无歌单", "输入名称新建一个歌单"); return; }
      box.innerHTML = names.map(function (n) {
        var name = typeof n === "string" ? n : (n.name || "");
        return '<div class="row-line"><div class="info"><b>' + esc(name) + '</b></div>' +
          '<button class="btn sm g" data-xmlist="' + esc(name) + '">查看</button>' +
          '<button class="btn sm p" data-xmlistplay="' + esc(name) + '">播放</button></div>';
      }).join("");
    } catch (e) {
      box.innerHTML = emptyBox("歌单读取失败", e.message || "");
    }
  }

  function bindXm() {
    var statusBtn = $("#xmStatusBtn");
    if (statusBtn) statusBtn.addEventListener("click", async function () {
      await xmLoadStatus();
      toast("登录状态已刷新");
    });

    var pwdBtn = $("#xmPwdBtn");
    if (pwdBtn) pwdBtn.addEventListener("click", async function () {
      var box = $("#xmQr");
      // 必须在用户点击的同步阶段开窗；await 之后再 open 会被浏览器当作弹窗拦截
      var win = window.open("about:blank", "_blank");
      if (!win) {
        box.innerHTML = '<div class="note">浏览器拦截了新窗口。请允许本站弹窗后重试；' +
          '或点「获取二维码」后再试一次。</div>';
        toast("新窗口被浏览器拦截，请允许弹窗");
        return;
      }
      pwdBtn.disabled = true;
      box.textContent = "正在获取小米登录链接…";
      try {
        var r = await xmApi("api/get_qrcode", { timeout: 15000 });
        if (r && r.already_logged_in) {
          win.close();
          box.innerHTML = '<div class="note">' + esc(r.message || "已登录") + "</div>";
          await xmLoadStatus();
          return;
        }
        var url = (r && r.login_url) || Xm.loginUrl;
        if (!url) {
          win.close();
          box.innerHTML = '<div class="note">未获取到登录链接，请点「获取二维码」重试</div>';
          return;
        }
        Xm.loginUrl = url;
        Xm.statusUrl = (r && r.status_url) || "";
        try { win.location.href = url; } catch (e2) { win.close(); window.open(url, "_blank"); }
        box.innerHTML = '<div class="note">已打开小米登录页，请用账号密码+短信验证码登录；' +
          '登录成功后回到这里点「检查登录状态」（约 5 分钟内有效）。' +
          '若新窗口没有跳转，可点 <a href="' + esc(url) + '" target="_blank" rel="noopener">这里手动打开</a></div>';
        toast("已打开小米登录页");
      } catch (e) {
        win.close();
        box.innerHTML = '<div class="note">' + esc(e.message || "获取登录链接失败") + "</div>";
      } finally {
        pwdBtn.disabled = false;
      }
    });

    var qrBtn = $("#xmQrBtn");
    if (qrBtn) qrBtn.addEventListener("click", async function () {
      var box = $("#xmQr");
      qrBtn.disabled = true;
      box.textContent = "生成中…";
      try {
        var r = await xmApi("api/get_qrcode", { timeout: 15000 });
        if (r && r.already_logged_in) {
          box.innerHTML = '<div class="note">' + esc(r.message || "已登录") + "</div>";
          await xmLoadStatus();
        } else if (r && r.success && r.qrcode_url) {
          Xm.loginUrl = r.login_url || "";
          Xm.statusUrl = r.status_url || "";
          var src = r.qrcode_url;
          if (src.indexOf("data:image") !== 0) {
            var img = await xmApi("qrimage?url=" + encodeURIComponent(src), { timeout: 10000 });
            src = (img && img.qrcode_url) || src;
          }
          box.innerHTML = '<img src="' + esc(src) + '" alt="米家登录二维码" style="max-width:220px;max-height:220px">' +
            '<div class="note mt">米家 App 扫码，或点「账号密码登录」在浏览器里登录；完成后点「检查登录状态」</div>';
        } else {
          box.innerHTML = '<div class="note">' + esc((r && r.message) || "二维码获取失败") + "</div>";
        }
      } catch (e) {
        box.innerHTML = '<div class="note">' + esc(e.message || "二维码获取失败") + "</div>";
      } finally {
        qrBtn.disabled = false;
      }
    });

    var devReload = $("#xmDevReload");
    if (devReload) devReload.addEventListener("click", async function () {
      await Promise.allSettled([xmLoadStatus(), xmLoadDevices(true), xmLoadPlaying()]);
      toast("设备已刷新");
    });

    var devBox = $("#xmDevices");
    if (devBox) devBox.addEventListener("click", function (e) {
      var b = e.target.closest("[data-xmdev]");
      if (!b) return;
      Xm.did = b.dataset.xmdev;
      var sel = $("#xmDid"); if (sel) sel.value = Xm.did;
      xmLoadDevices(); xmLoadPlaying();
    });

    var playUrl = $("#xmPlayUrl");
    if (playUrl) playUrl.addEventListener("click", async function () {
      var url = ($("#xmUrl").value || "").trim();
      var did = ($("#xmDid").value || "").trim();
      if (!url) { toast("请填写媒体链接", true); return; }
      playUrl.disabled = true;
      try {
        await xmApi("playurl?did=" + encodeURIComponent(did) + "&url=" + encodeURIComponent(url), { timeout: 15000 });
        toast("已下发播放");
        setTimeout(xmLoadPlaying, 1200);
      } catch (e) { toast(e.message || "下发失败", true); }
      finally { playUrl.disabled = false; }
    });

    var stopBtn = $("#xmStop");
    if (stopBtn) stopBtn.addEventListener("click", async function () {
      var did = ($("#xmDid").value || "").trim();
      stopBtn.disabled = true;
      try {
        await xmApi("device/stop", { method: "POST", body: { did: did }, timeout: 12000 });
        toast("已停止"); setTimeout(xmLoadPlaying, 1000);
      } catch (e) { toast(e.message || "停止失败", true); }
      finally { stopBtn.disabled = false; }
    });

    var ttsBtn = $("#xmTtsBtn");
    if (ttsBtn) ttsBtn.addEventListener("click", async function () {
      var text = ($("#xmTts").value || "").trim();
      var did = ($("#xmDid").value || "").trim();
      if (!text) { toast("请填写播报内容", true); return; }
      ttsBtn.disabled = true;
      try {
        await xmApi("playtts?did=" + encodeURIComponent(did) + "&text=" + encodeURIComponent(text), { timeout: 15000 });
        toast("已播报");
      } catch (e) { toast(e.message || "播报失败", true); }
      finally { ttsBtn.disabled = false; }
    });

    var refVol = $("#xmRefVolume");
    if (refVol) refVol.addEventListener("click", async function () {
      var did = ($("#xmDid").value || "").trim();
      try {
        var r = await xmApi("getvolume?did=" + encodeURIComponent(did), { timeout: 8000 });
        if (r && typeof r.volume === "number") { $("#xmVolume").value = r.volume; toast("当前音量 " + r.volume); }
      } catch (e) { toast(e.message || "读取失败", true); }
    });

    var setVol = $("#xmSetVolume");
    if (setVol) setVol.addEventListener("click", async function () {
      var did = ($("#xmDid").value || "").trim();
      var v = parseInt($("#xmVolume").value, 10);
      try {
        await xmApi("setvolume", { method: "POST", body: { did: did, volume: v }, timeout: 8000 });
        toast("音量已设为 " + v);
      } catch (e) { toast(e.message || "设置失败", true); }
    });

    var searchBtn = $("#xmSearchBtn");
    if (searchBtn) searchBtn.addEventListener("click", function () {
      xmLoadSongs(($("#xmSearch").value || "").trim());
    });
    var refreshList = $("#xmRefreshList");
    if (refreshList) refreshList.addEventListener("click", async function () {
      refreshList.disabled = true;
      try { await xmApi("refreshlist", { method: "POST", timeout: 20000 }); toast("曲库已刷新"); }
      catch (e) { toast(e.message || "刷新失败", true); }
      finally { refreshList.disabled = false; }
      xmLoadSongs("");
    });

    var songsBox = $("#xmSongs");
    if (songsBox) songsBox.addEventListener("click", async function (e) {
      var b = e.target.closest("[data-xmsong]");
      if (!b) return;
      var did = ($("#xmDid").value || "").trim();
      try {
        await xmApi("playmusic", { method: "POST", body: { did: did, musicname: b.dataset.xmsong, searchkey: "" }, timeout: 15000 });
        toast("已点播：" + b.dataset.xmsong);
        setTimeout(xmLoadPlaying, 1200);
      } catch (err) { toast(err.message || "点播失败", true); }
    });

    var listAdd = $("#xmListAdd");
    if (listAdd) listAdd.addEventListener("click", async function () {
      var name = ($("#xmNewList").value || "").trim();
      if (!name) { toast("请填写歌单名称", true); return; }
      try {
        await xmApi("playlistadd", { method: "POST", body: { name: name }, timeout: 8000 });
        $("#xmNewList").value = ""; toast("歌单已创建"); xmLoadLists();
      } catch (e) { toast(e.message || "创建失败", true); }
    });

    var listsBox = $("#xmLists");
    if (listsBox) listsBox.addEventListener("click", async function (e) {
      var play = e.target.closest("[data-xmlistplay]");
      var view = e.target.closest("[data-xmlist]");
      var did = ($("#xmDid").value || "").trim();
      if (play) {
        try {
          await xmApi("playmusiclist", { method: "POST", body: { did: did, listname: play.dataset.xmlistplay, musicname: "" }, timeout: 15000 });
          toast("已播放歌单"); setTimeout(xmLoadPlaying, 1200);
        } catch (err) { toast(err.message || "播放失败", true); }
      } else if (view) {
        try {
          var r = await xmApi("playlistmusics?name=" + encodeURIComponent(view.dataset.xmlist), { timeout: 8000 });
          var musics = (r && r.musics) || [];
          openModal('<h3>' + esc(view.dataset.xmlist) + '</h3><div>' +
            (musics.length ? musics.map(function (m) { return '<div class="row-line"><span>' + esc(m) + '</span></div>'; }).join("") : '<p class="note">歌单为空</p>') +
            '</div><div class="btn-row mt"><button class="btn g" id="xmModalClose">关闭</button></div>',
            function (box) { $("#xmModalClose", box).addEventListener("click", closeModal); });
        } catch (err) { toast(err.message || "读取失败", true); }
      }
    });
  }

  /* ---------------------------------------------------------------- 弹窗 */

  function openModal(html, mount, wide) {
    var mask = $("#modalMask"), box = $("#modalBox");
    box.className = "modal" + (wide ? " wide" : "");
    box.innerHTML = html;
    mask.classList.add("on");
    if (mount) mount(box);
  }

  function closeModal() {
    $("#modalMask").classList.remove("on");
    $("#modalBox").innerHTML = "";
    $("#modalBox").className = "modal";
  }

  /* ---------------------------------------------------------------- 事件绑定 */

  function bind() {
    $("#nav").addEventListener("click", function (e) {
      var it = e.target.closest(".item");
      if (!it) return;
      if (it.dataset.href) { window.open(it.dataset.href, "_blank", "noopener"); return; }
      activate(it.dataset.view);
    });
    window.addEventListener("hashchange", function () {
      activate((location.hash || "#overview").slice(1), true);
    });

    document.addEventListener("click", async function (e) {
      var goto = e.target.closest("[data-goto]");
      if (goto) {
        activate(goto.dataset.goto);
        return;
      }
      var close = e.target.closest("[data-close]");
      if (close) { closeModal(); return; }

      var color = e.target.closest(".chip[data-color]");
      if (color) {
        var target = color.dataset.target;
        if (target === "new") newColor = color.dataset.color;
        $$('.chip[data-target="' + target + '"]').forEach(function (x) { x.classList.toggle("on", x === color); });
        return;
      }

      var chip = e.target.closest(".chip[data-prefix]");
      if (chip) {
        State.lib.prefix = chip.dataset.prefix || "";
        renderBookChips();
        loadBooks(true);
        return;
      }

      var vfolder = e.target.closest("[data-vfolder]");
      if (vfolder) {
        State.video.prefix = vfolder.dataset.vfolder || "";
        State.video.q = "";
        loadVideo();
        return;
      }
      var vplay = e.target.closest("[data-vplay]");
      if (vplay) {
        openVideoPreview(vplay.dataset.vplay);
        return;
      }

      var wordBtn = e.target.closest("[data-word]");
      if (wordBtn) {
        wordAction(wordBtn);
        return;
      }

      var act = e.target.closest("[data-act]");
      if (!act) return;
      var a = act.dataset.act;

      if (a === "complete" || a === "defer" || a === "skip") {
        slotAction(act.dataset.id, a, act.dataset.date, act);
      } else if (a === "audition") {
        act.disabled = true;
        try {
          await api("/api/speaker/play-path", { method: "POST", body: { path: act.dataset.path, volume: 25 }, timeout: 20000 });
          toast("试听已下发音箱");
        } catch (err) {
          toast(err.message, true);
        } finally {
          act.disabled = false;
        }
      } else if (a === "rename-dev") {
        var dev = (State.devices || []).filter(function (x) { return x.device_id === act.dataset.id; })[0];
        if (dev) openRenameSpeaker(dev);
      } else if (a === "audition-dev") {
        act.disabled = true;
        try {
          await api("/api/speaker/test", { method: "POST", body: { device_id: act.dataset.id, volume: 25 }, timeout: 90000 });
          toast("试听已下发（首次扫描音频库约 1 分钟）");
        } catch (err) {
          toast(err.message, true);
        } finally {
          act.disabled = false;
        }
      } else if (a === "switch") {
        localStorage.setItem(PROFILE_KEY, act.dataset.id);
        location.reload();
      } else if (a === "rename") {
        var p = State.profiles.filter(function (x) { return x.id === act.dataset.id; })[0];
        if (p) openRename(p);
      } else if (a === "remove") {
        var pr = State.profiles.filter(function (x) { return x.id === act.dataset.id; })[0];
        if (pr) openRemove(pr);
      } else if (a === "q-play") {
        playQueueIndex(Number(act.dataset.index));
      } else if (a === "q-remove") {
        act.disabled = true;
        try {
          await api("/api/speaker/queue/" + encodeURIComponent(act.dataset.key) +
            "?profile_id=" + encodeURIComponent(State.profile) + "&date=" + iso(new Date()), { method: "DELETE" });
          toast("已从队列移除");
          loadQueue();
        } catch (err) {
          toast(err.message, true);
          act.disabled = false;
        }
      }
    });

    $("#libSeg").addEventListener("click", function (e) {
      var b = e.target.closest("button[data-lib]");
      if (b && b.dataset.lib !== State.libTab) setLibTab(b.dataset.lib);
    });

    var st;
    $("#libSearch").addEventListener("input", function () {
      State.lib.q = this.value.trim();
      clearTimeout(st);
      st = setTimeout(function () {
        if (State.libTab === "book") loadBooks(true);
        else if (State.libTab === "audio") loadAudio();
      }, 320);
    });

    $("#calPrev").onclick = function () {
      State.month = new Date(State.month.getFullYear(), State.month.getMonth() - 1, 1);
      loadPlan();
    };
    $("#calNext").onclick = function () {
      State.month = new Date(State.month.getFullYear(), State.month.getMonth() + 1, 1);
      loadPlan();
    };
    $("#calThis").onclick = function () {
      var n = new Date();
      State.month = new Date(n.getFullYear(), n.getMonth(), 1);
      State.selectedDay = iso(n);
      loadPlan();
    };
    $("#calGrid").addEventListener("click", function (e) {
      var cell = e.target.closest(".cal-cell[data-date]");
      if (!cell) return;
      State.selectedDay = cell.dataset.date;
      renderCalendar();
      renderPlanDay();
      loadWords();
    });

    $("#planImport").onclick = importPlan;
    $("#pfRelative").onchange = syncRelativeForm;
    syncRelativeForm();
    $("#planRecalc").onclick = recalcToday;
    $("#planLockBtn").onclick = function () { setPlanLock(!State.planLocked); };
    $("#planFormatConfirm").oninput = refreshFormatBtn;
    $("#maintTasksBtn").onclick = function () { runMaintenance("tasks", this); };
    $("#maintReviewsBtn").onclick = function () { runMaintenance("reviews", this); };
    $("#maintMasteryBtn").onclick = function () { runMaintenance("mastery", this); };
    $("#planPick").onclick = function () { $("#planFile").click(); };
    $("#planFile").onchange = function () {
      var f = this.files && this.files[0];
      if (!f) return;
      var rd = new FileReader();
      rd.onload = function () { $("#pfJson").value = rd.result; toast("已读取 " + f.name); };
      rd.readAsText(f, "utf-8");
      this.value = "";
    };

    $("#ovRefresh").onclick = refreshCurrent;

    $("#pfCreate").onclick = createProfile;

    $("#bcSwitch").onclick = function () { this.classList.toggle("on"); };
    $("#bcSave").onclick = saveBroadcast;

    // A1：独立复习池（与日预算 30% 解耦）
    var rpInput = $("#rpMinutes");
    if (rpInput) {
      api("/api/admin/review-pool").then(function (r) {
        if (r && typeof r.review_pool_min === "number") rpInput.value = r.review_pool_min;
      }).catch(function () {});
    }
    $("#rpSave").onclick = async function () {
      var btn = this;
      btn.disabled = true;
      try {
        var val = Math.max(0, Math.min(240, Number($("#rpMinutes").value || 0)));
        var r = await api("/api/admin/review-pool", {
          method: "POST", body: { review_pool_min: val }
        });
        toast("复习池已保存为 " + r.review_pool_min + " 分钟");
      } catch (e) {
        toast("保存失败：" + e.message, true);
      } finally {
        btn.disabled = false;
      }
    };
    $("#bcPreview").onclick = previewBroadcast;

    $("#spDevices").addEventListener("click", function (e) {
      var sw = e.target.closest(".switch[data-dev]");
      if (sw) sw.classList.toggle("on");
    });
    $("#spSave").onclick = async function () {
      var ids = $$("#spDevices .switch.on").map(function (x) { return x.dataset.dev; });
      if (!ids.length) { toast("至少选择一台音箱", true); return; }
      this.disabled = true;
      try {
        await api("/api/speakers/config", { method: "POST", body: { selected: ids } });
        toast("播放组已保存");
        loadSpeakerDevices();
        updateVolTargets();
      } catch (e) {
        toast(e.message, true);
      } finally {
        this.disabled = false;
      }
    };
    $("#spStop").onclick = async function () {
      this.disabled = true;
      try {
        await api("/api/speaker/stop?all=true", { method: "POST", timeout: 20000 });
        toast("已停止全部音箱");
      } catch (e) {
        toast(e.message, true);
      } finally {
        this.disabled = false;
      }
    };
    $("#spReload").onclick = loadSpeakerDevices;
    $("#qAdd").onclick = openQueueAdd;

    $("#plPlay").onclick = function () { playQueueIndex(State.player.index); };
    $("#plPause").onclick = function () { playerControl("pause", "暂停"); };
    $("#plResume").onclick = function () { playerControl("resume", "继续"); };
    $("#plPrev").onclick = function () { playQueueIndex(State.player.index - 1); };
    $("#plNext").onclick = function () { playQueueIndex(State.player.index + 1); };
    $("#plStop").onclick = function () { playerControl("stop", "停止"); };
    $("#plVolApply").onclick = applyPlayVolume;
    $("#plVolume").oninput = function () { $("#plVolLabel").textContent = this.value; };

    $("#syRecalc").onclick = recalcToday;
    $("#syCache").onclick = clearCache;
    if ($("#mpSave")) $("#mpSave").onclick = saveMediaPaths;

    document.addEventListener("keydown", function (e) {
      if (e.key === "Escape") closeModal();
    });
    $("#modalMask").addEventListener("click", function (e) {
      if (e.target === this) closeModal();
    });
    bindXm();
  }

  /* ---------------------------------------------------------------- 启动 */

  async function boot() {
    if (window.TEMPORIS) window.TEMPORIS.boot();
    renderSkins();
    bind();
    $("#datePill").textContent = cnDate(new Date());

    try {
      var r = await api("/api/profiles");
      State.profiles = (r && r.profiles) || [];
    } catch (e) {
      State.profiles = [];
      toast("档案读取失败：" + e.message, true);
    }
    var saved = localStorage.getItem(PROFILE_KEY);
    var hit = State.profiles.filter(function (p) { return p.id === saved; })[0];
    State.profile = hit ? saved : (State.profiles[0] ? State.profiles[0].id : "p-kids");
    if (!hit && State.profiles[0]) localStorage.setItem(PROFILE_KEY, State.profile);
    renderProfileSeg();
    renderSideProfile();

    // 侧栏服务状态：轻量探测，失败就显示告警，不阻塞页面
    Promise.allSettled([
      api("/api/admin/health", { timeout: 6000 }),
      api("/api/media/status", { timeout: 6000 }),
      api("/api/speakers", { timeout: 8000 }),
      api("/api/broadcast", { timeout: 6000 })
    ]).then(function (r) {
      var h = r[0].status === "fulfilled" ? r[0].value : null;
      var jf = r[1].status === "fulfilled" ? r[1].value : null;
      var sp = r[2].status === "fulfilled" ? r[2].value : null;
      var bc = r[3].status === "fulfilled" ? r[3].value : null;
      setSideVersion(h && h.version);
      setSideSvc([
        { state: h && h.ok ? "ok" : "bad", text: h && h.ok ? "后端服务正常" : "后端服务异常" },
        { state: jf && jf.ok ? "ok" : "warn", text: jf && jf.ok ? "本地媒体正常" : "媒体目录异常" },
        { state: sp && (sp.selected || []).length ? "ok" : "warn", text: sp && (sp.selected || []).length ? "音箱 " + sp.selected.length + " 台在线" : "音箱未就绪" },
        { state: bc && bc.enabled ? "ok" : "warn", text: bc && bc.enabled ? "播报 " + bc.time + " 启用" : "晨间播报关闭" }
      ]);
    });

    activate((location.hash || "#overview").slice(1), true);
  }

  boot();
})();
