const $ = (s, e = document) => e.querySelector(s), $$ = (s, e = document) => [...e.querySelectorAll(s)];

// Menu button on phones
const bar = $(".bar"), menu = $(".menu");
const open = on => { bar.classList.toggle("open", on); menu.setAttribute("aria-expanded", on); };
menu.addEventListener("click", () => open(!bar.classList.contains("open")));
document.addEventListener("keydown", e => { if (e.key === "Escape" && bar.classList.contains("open")) { open(false); menu.focus(); } });
document.addEventListener("click", e => { if (!bar.contains(e.target)) open(false); });

const still = matchMedia("(prefers-reduced-motion: reduce)").matches;

// The header turns to glass once the page moves
const down = () => bar.classList.toggle("down", scrollY > 12);
addEventListener("scroll", down, { passive: true }); down();

// The lit pill that slides through the menu
const nav = $("#nav"), here = $("a[aria-current]:not(.get)", nav), thumb = nav.insertBefore(document.createElement("i"), nav.firstChild);
thumb.className = "thumb"; nav.classList.add("slides");
const slide = (to, at = "go") => {
  thumb.classList.toggle("go", at === "go" && thumb.classList.contains("on")); thumb.classList.toggle("on", !!to);
  if (to) Object.assign(thumb.style, { transform: `translate(${to.offsetLeft}px, ${to.offsetTop}px)`, width: to.offsetWidth + "px", height: to.offsetHeight + "px" });
};
const rest = at => slide(here, at);
$$("a:not(.get)", nav).forEach(a => { a.addEventListener("pointerenter", () => slide(a)); a.addEventListener("focus", () => slide(a)); });
nav.addEventListener("pointerleave", () => rest()); nav.addEventListener("focusout", () => rest());
rest("now"); document.fonts?.ready.then(() => rest("now")); addEventListener("resize", () => rest("now"));

// The television on the home page: press a channel, or scroll through them
const glass = $(".glass");
if (glass) {
  const keys = $$(".dial button"), flip = $(".flip"), stage = $(".stage"); let on = 0;
  const pick = async i => {
    if (i === on) return; on = i; const b = keys[i];
    keys.forEach(o => o.setAttribute("aria-pressed", o === b));
    const next = new Image(); next.src = b.dataset.src;
    await next.decode().catch(() => {});
    if (on !== i) return; // another channel was picked meanwhile
    const img = $("img", glass); img.src = b.dataset.src; img.alt = b.dataset.alt;
    $(".says").innerHTML = ""; $(".says").append(Object.assign(document.createElement("strong"), { textContent: b.textContent.trim() + ". " }), b.dataset.says);
    glass.classList.remove("zap"); void glass.offsetWidth; glass.classList.add("zap");
  };
  const room = () => flip.offsetHeight - innerHeight, riding = () => flip.classList.contains("ride");
  const fits = () => { if (still) return; flip.classList.add("ride"); if (innerHeight < 600 || stage.scrollHeight > innerHeight + 1) flip.classList.remove("ride"); };
  const ride = () => { if (!riding()) return; const p = (scrollY - flip.offsetTop) / room(); if (p > -.2 && p < 1.2) pick(Math.min(keys.length - 1, Math.max(0, Math.floor(p * keys.length)))); };
  keys.forEach((b, i) => b.addEventListener("click", () => riding() ? scrollTo({ top: flip.offsetTop + room() * (i + .5) / keys.length, behavior: "instant" }) : pick(i)));
  let wide = innerWidth; fits(); ride();
  addEventListener("scroll", ride, { passive: true });
  addEventListener("resize", () => { if (innerWidth !== wide) { wide = innerWidth; fits(); ride(); } }); // a phone's address bar only changes the height
  new IntersectionObserver((e, o) => { if (e[0].isIntersecting) { o.disconnect(); keys.forEach(b => { new Image().src = b.dataset.src; }); } }, { rootMargin: "600px" }).observe(flip);
}

// Things move into place as you reach them
if (!still && "IntersectionObserver" in window) {
  const below = e => e.getBoundingClientRect().top > innerHeight * .92;
  const seen = new IntersectionObserver(es => es.forEach(({ isIntersecting, boundingClientRect: r, target: t }) => {
    if (!isIntersecting && r.top > 0) return;
    seen.unobserve(t);
    if (t.matches(".trio")) return t.classList.remove("shut");
    if (t.matches(".code")) return t.classList.add("roll");
    t.classList.add("in");
    setTimeout(() => { t.classList.remove("rv", "in"); t.style.removeProperty("--d"); }, 1700); // hovering has its own movement
  }), { rootMargin: "0px 0px -8% 0px" });
  for (const group of $$(".cards, .wall, .pair ul, .steps, .get2, .ways")) [...group.children].forEach((e, i) => e.style.setProperty("--d", (i % (group.matches(".pair ul, .steps") ? 9 : 3)) * .08 + "s"));
  $$(".card, .wall a, .pair li, .steps li, .get2 > div, .shot, .ver").filter(below).forEach(e => { e.classList.add("rv"); seen.observe(e); });
  $$(".trio").filter(below).forEach(e => { e.classList.add("shut"); seen.observe(e); });
  $$(".code").forEach(e => seen.observe(e));
}

// Screenshots open large
const box = $("dialog");
if (box) {
  const all = $$(".wall a"); let at = 0;
  const show = i => { at = (i + all.length) % all.length; const a = all[at]; $("img", box).src = a.href; $("img", box).alt = $("img", a).alt; $("p", box).textContent = a.textContent.trim(); };
  all.forEach((a, i) => a.addEventListener("click", e => { e.preventDefault(); show(i); box.showModal(); }));
  $("[data-prev]", box).onclick = () => show(at - 1); $("[data-next]", box).onclick = () => show(at + 1); $("[data-close]", box).onclick = () => box.close();
  box.addEventListener("click", e => { if (e.target === box) box.close(); });
  box.addEventListener("keydown", e => { if (e.key === "ArrowLeft") show(at - 1); if (e.key === "ArrowRight") show(at + 1); });
}

// The newest version, next to the download buttons. They work without it: they always lead to the newest release.
if ($("[data-version]")) fetch("https://api.github.com/repos/Nucl3arTurtl3/Ghost-Player/releases/latest").then(r => r.ok ? r.json() : null).then(r => {
  if (!r || !/^v[\d.]+$/.test(r.tag_name)) return;
  const apk = (r.assets || []).find(a => a.name === "ghost-cable-tv.apk"), date = new Date(r.published_at).toLocaleDateString(undefined, { day: "numeric", month: "long", year: "numeric" });
  $$("[data-version]").forEach(e => e.textContent = "Version " + r.tag_name.slice(1) + (apk ? ", " + Math.round(apk.size / 1048576) + " MB" : "") + ", " + date + ". ");
}).catch(() => {});
