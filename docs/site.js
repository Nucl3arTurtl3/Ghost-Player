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

// The guide on the home page: scrolling moves the time, and what comes on is shown on the television
const tv = $(".tv");
if (tv) {
  const keys = $$(".lane button", tv), glass = $(".glass"), about = $(".about"), all = 14, end = 12;
  // Its hours start at your own half hour
  const from = new Date(); from.setMinutes(from.getMinutes() < 30 ? 0 : 30, 0, 0);
  $(".times ul").append(...Array.from({ length: all }, (_, i) => {
    const li = document.createElement("li"), s = li.appendChild(document.createElement("span"));
    li.style.cssText = `--at:${i};--for:1`; s.textContent = new Date(+from + i * 18e5).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" }); return li;
  }));
  let on = 0;
  const pick = async i => {
    if (i === on) return; on = i; const b = keys[i];
    keys.forEach(o => o.setAttribute("aria-pressed", o === b));
    $("h2", about).textContent = b.textContent; $("p", about).textContent = b.dataset.says;
    const next = new Image(); next.src = b.dataset.src;
    await next.decode().catch(() => {});
    if (on !== i) return; // another one came on meanwhile
    const img = $("img", glass); img.src = b.dataset.src; img.alt = b.dataset.alt;
    glass.classList.remove("zap"); void glass.offsetWidth; glass.classList.add("zap");
  };
  const lists = $$(".lane ul", tv), line = $(".line"), stage = $(".stage");
  let shows = [], u, view, chan;
  const riding = () => tv.classList.contains("ride"), room = () => tv.offsetHeight - innerHeight;
  const ride = () => {
    if (!riding()) return;
    const p = Math.min(1, Math.max(0, (scrollY - tv.offsetTop) / room())), t = .3 + p * (end - .6), shift = p * Math.max(0, all * u - view);
    lists.forEach(l => { l.style.transform = `translateX(${-shift}px)`; });
    line.style.transform = `translateX(${t * u - shift}px)`;
    // A programme's name stays in sight while any of it does
    shows.forEach(s => { s.name.style.transform = `translateX(${Math.max(0, Math.min(shift - s.at * u, s.spare))}px)`; s.li.classList.toggle("on", s.at <= t && t < s.at + s.for); });
    pick(Math.min(keys.length - 1, Math.floor(t / 2)));
  };
  const fits = () => {
    tv.classList.toggle("ride", !still); if (innerHeight < 560 || stage.scrollHeight > innerHeight + 1) tv.classList.remove("ride");
    view = $(".lane", tv).clientWidth; u = lists[0].offsetWidth / all;
    if (!riding()) { [...lists, ...shows.map(s => s.name)].forEach(e => { e.style.transform = ""; }); shows.forEach(s => s.li.classList.remove("on")); return; }
    shows = $$(".lane li[data-at]", tv).map(li => { const name = $("span", li); return { li, name, at: +li.dataset.at, for: +li.dataset.for, spare: Math.max(0, li.offsetWidth - name.offsetWidth - (name.parentNode === li ? 0 : 14)) }; });
    ride();
  };
  const go = i => riding() ? scrollTo({ top: tv.offsetTop + room() * (2 * i + .7) / (end - .6), behavior: "instant" }) : pick(i);
  keys.forEach((b, i) => { b.addEventListener("click", () => go(i)); b.addEventListener("focus", () => { if (b.matches(":focus-visible")) go(i); }); });
  let wide = innerWidth, due = false; fits(); document.fonts?.ready.then(fits);
  addEventListener("scroll", () => { if (!due) { due = true; requestAnimationFrame(() => { due = false; ride(); }); } }, { passive: true });
  addEventListener("resize", () => { if (innerWidth !== wide) { wide = innerWidth; fits(); } }); // a phone's address bar only changes the height
  addEventListener("load", () => keys.forEach(b => { new Image().src = b.dataset.src; }));
}

// The pill beside the text lights up for the part you are reading
const parts = $$(".side .pills a").map(a => [a, document.getElementById(a.hash.slice(1))]);
if (parts.length) {
  const read = () => { let at = parts[0]; for (const p of parts) if (p[1].getBoundingClientRect().top < innerHeight * .4) at = p; if (scrollY + innerHeight > document.documentElement.scrollHeight - 4) at = parts.at(-1); parts.forEach(p => p[0].classList.toggle("at", p === at)); };
  addEventListener("scroll", read, { passive: true }); read();
}

// Pictures switch on, the phones fan out and the code is typed in as you reach them
if (!still && "IntersectionObserver" in window) {
  const below = e => e.getBoundingClientRect().top > innerHeight * .92;
  const start = { ".trio": e => e.classList.remove("shut"), ".code": e => { e.classList.remove("wait"); e.classList.add("type"); }, img: e => { e.classList.remove("off"); e.classList.add("lights"); } };
  const seen = new IntersectionObserver(es => es.forEach(({ isIntersecting, boundingClientRect: r, target: t }) => {
    if (!isIntersecting && r.top > 0) return;
    seen.unobserve(t); start[Object.keys(start).find(k => t.matches(k))](t);
  }), { rootMargin: "0px 0px -12% 0px" });
  for (const [what, name] of [[".trio", "shut"], [".code", "wait"], [".shot, .wall img", "off"]]) $$(what).filter(below).forEach(e => { e.classList.add(name); seen.observe(e); });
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
