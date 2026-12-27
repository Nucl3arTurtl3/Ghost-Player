// Shows the newest version next to the download buttons. The buttons work without it: they always lead to the newest release.
fetch("https://api.github.com/repos/StupidButtDragon/Ghost-Player/releases/latest").then(r => r.ok ? r.json() : null).then(r => {
  if (!r || !/^v[\d.]+$/.test(r.tag_name)) return;
  const apk = (r.assets || []).find(a => a.name === "ghost-cable-tv.apk");
  const date = new Date(r.published_at).toLocaleDateString(undefined, { day: "numeric", month: "long", year: "numeric" });
  document.querySelectorAll("[data-version]").forEach(e => {
    e.textContent = "Version " + r.tag_name.slice(1) + (apk ? ", " + Math.round(apk.size / 1048576) + " MB" : "") + ", " + date + ". ";
  });
}).catch(() => {});
