const $ = (s, e = document) => e.querySelector(s), $$ = (s, e = document) => [...e.querySelectorAll(s)];

// Menu button on phones
const bar = $(".bar"), menu = $(".menu");
const open = on => { bar.classList.toggle("open", on); menu.setAttribute("aria-expanded", on); };
menu.addEventListener("click", () => open(!bar.classList.contains("open")));
document.addEventListener("keydown", e => { if (e.key === "Escape" && bar.classList.contains("open")) { open(false); menu.focus(); } });
document.addEventListener("click", e => { if (!bar.contains(e.target)) open(false); });

// The television on the home page
const glass = $(".glass");
if (glass) $$(".dial button").forEach(b => b.addEventListener("click", async () => {
  $$(".dial button").forEach(o => o.setAttribute("aria-pressed", o === b));
  const next = new Image(); next.src = b.dataset.src;
  await next.decode().catch(() => {});
  if (b.getAttribute("aria-pressed") !== "true") return; // another channel was picked meanwhile
  const img = $("img", glass); img.src = b.dataset.src; img.alt = b.dataset.alt;
  $(".says").innerHTML = ""; $(".says").append(Object.assign(document.createElement("strong"), { textContent: b.textContent.trim() + ". " }), b.dataset.says);
  glass.classList.remove("zap"); void glass.offsetWidth; glass.classList.add("zap");
}));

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
if ($("[data-version]")) fetch("https://api.github.com/repos/StupidButtDragon/Ghost-Player/releases/latest").then(r => r.ok ? r.json() : null).then(r => {
  if (!r || !/^v[\d.]+$/.test(r.tag_name)) return;
  const apk = (r.assets || []).find(a => a.name === "ghost-cable-tv.apk"), date = new Date(r.published_at).toLocaleDateString(undefined, { day: "numeric", month: "long", year: "numeric" });
  $$("[data-version]").forEach(e => e.textContent = "Version " + r.tag_name.slice(1) + (apk ? ", " + Math.round(apk.size / 1048576) + " MB" : "") + ", " + date + ". ");
}).catch(() => {});
