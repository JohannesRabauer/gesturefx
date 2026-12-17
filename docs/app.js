(() => {
  const reduce = matchMedia("(prefers-reduced-motion: reduce)").matches;

  // gallery filter
  const tabs = [...document.querySelectorAll(".tab")];
  const cards = [...document.querySelectorAll(".card")];
  tabs.forEach(t => t.addEventListener("click", () => {
    tabs.forEach(o => o.setAttribute("aria-pressed", String(o === t)));
    cards.forEach(c => { c.hidden = t.dataset.filter !== "all" && c.dataset.group !== t.dataset.filter; });
  }));

  // effect clips: every [data-clip] still gets its looping video laid over it. The video is created (and so downloaded)
  // only when the still comes into view or is hovered, plays while it is visible and pauses when it is not.
  // Reduced motion, data saver and browsers without IntersectionObserver keep the stills.
  const hosts = [...document.querySelectorAll("[data-clip]")];
  const seen = new Set();
  const clips = !reduce && "IntersectionObserver" in window && !(navigator.connection && navigator.connection.saveData);
  const video = host => {
    const img = host.querySelector("img"), v = document.createElement("video");
    for (const a of ["muted", "loop", "playsinline", "disablepictureinpicture"]) v.setAttribute(a, "");
    v.muted = true;
    v.preload = "none";
    v.poster = img.currentSrc || img.src;
    v.width = 960;
    v.height = 540;
    v.tabIndex = -1;
    v.setAttribute("aria-hidden", "true"); // the still underneath keeps the alt text
    for (const [ext, type] of [["webm", "video/webm"], ["mp4", "video/mp4"]]) {
      const src = document.createElement("source");
      src.src = `clips/${host.dataset.clip}.${ext}`;
      src.type = type;
      v.append(src);
    }
    v.addEventListener("playing", () => host.classList.add("ready", "live"));
    v.addEventListener("pause", () => host.classList.remove("live"));
    if (host.classList.contains("media")) host.insertAdjacentHTML("beforeend", '<span class="tag" aria-hidden="true"><i></i>LIVE</span>');
    host.append(v);
    return v;
  };
  const sync = host => {
    if (!clips) return;
    let v = host.querySelector("video");
    const show = seen.has(host) && !document.hidden && (!host.parentElement.matches("[data-rotator]") || host.classList.contains("on"));
    if (show) (v || video(host)).play().catch(() => {}); // a refused autoplay leaves the still
    else if (v) v.pause();
  };
  if (clips) {
    const io = new IntersectionObserver(es => es.forEach(e => {
      if (e.isIntersecting) seen.add(e.target); else seen.delete(e.target);
      setTimeout(sync, e.isIntersecting ? 250 : 0, e.target); // a tile that only scrolls past loads nothing
    }));
    hosts.forEach(h => {
      io.observe(h);
      h.addEventListener("pointerenter", () => { seen.add(h); sync(h); });
    });
    document.addEventListener("visibilitychange", () => hosts.forEach(sync));
  }

  // hero: slowly rotate the examples (all stay in the page; paused for reduced motion and while hovered or focused)
  const rot = document.querySelector("[data-rotator]");
  if (rot && !reduce) {
    const figs = [...rot.children];
    let i = 0, paused = false;
    rot.addEventListener("pointerenter", () => paused = true);
    rot.addEventListener("pointerleave", () => paused = false);
    setInterval(() => {
      if (paused || document.hidden) return;
      figs[i].classList.remove("on");
      sync(figs[i]);
      i = (i + 1) % figs.length;
      figs[i].classList.add("on");
      sync(figs[i]);
    }, 4200);
  }

  // reveal on scroll
  const items = document.querySelectorAll(".reveal");
  if ("IntersectionObserver" in window && !reduce) {
    const io = new IntersectionObserver(es => es.forEach(e => { if (e.isIntersecting) { e.target.classList.add("in"); io.unobserve(e.target); } }), { threshold: .12 });
    items.forEach(el => io.observe(el));
  } else items.forEach(el => el.classList.add("in"));

  // copy buttons
  document.querySelectorAll(".copy").forEach(b => b.addEventListener("click", async () => {
    const text = document.getElementById(b.dataset.target).innerText;
    try { await navigator.clipboard.writeText(text); b.textContent = "COPIED"; } catch { b.textContent = "PRESS CTRL+C"; }
    setTimeout(() => b.textContent = "COPY", 1800);
  }));
})();
