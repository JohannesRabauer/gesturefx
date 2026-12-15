(() => {
  const reduce = matchMedia("(prefers-reduced-motion: reduce)").matches;

  // gallery filter
  const tabs = [...document.querySelectorAll(".tab")];
  const cards = [...document.querySelectorAll(".card")];
  tabs.forEach(t => t.addEventListener("click", () => {
    tabs.forEach(o => o.setAttribute("aria-pressed", String(o === t)));
    cards.forEach(c => { c.hidden = t.dataset.filter !== "all" && c.dataset.group !== t.dataset.filter; });
  }));

  // hero: slowly rotate the example pictures (all stay in the page; paused for reduced motion and while hovered or focused)
  const rot = document.querySelector("[data-rotator]");
  if (rot && !reduce) {
    const figs = [...rot.children];
    let i = 0, paused = false;
    rot.addEventListener("pointerenter", () => paused = true);
    rot.addEventListener("pointerleave", () => paused = false);
    setInterval(() => {
      if (paused || document.hidden) return;
      figs[i].classList.remove("on");
      i = (i + 1) % figs.length;
      figs[i].classList.add("on");
    }, 3200);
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
