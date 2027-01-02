#!/usr/bin/env python3
"""Writes the website's pages into docs/ (GitHub Pages). Run it after changing CHANGELOG.md: What's New is made from it."""
import html, os, re
os.chdir(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
REPO = "https://github.com/Nucl3arTurtl3/Ghost-Player"; APK = REPO + "/releases/latest/download/ghost-cable-tv.apk"
CHAT = "https://cipherline.chat/invite/9FinayOsUBw"; SHOP = "https://ghostcable.vip"; CODE = "8877900"
import re as _re; VERSION = _re.search(r'versionName = "([0-9.]+)"', open("app/build.gradle.kts").read())[1]
PC = f"{REPO}/releases/latest/download/ghost-cable-tv-"  # apk.yml puts the computer files into every release, under these names
SCAN = "https://www.virustotal.com/gui/url/33550a20d2e94c646eff6f2214e8250e297917bcc13de0ef3a20aedd327054c1/gti-summary"  # VirusTotal's report on APK, the download link
COUNTER = "https://nucl3arturtl3.goatcounter.com/count"  # visits to the website, without cookies; the app is not counted
SITE = "https://nucl3arturtl3.github.io/Ghost-Player/docs/"

def ic(name):
    x = open(f"app/src/main/res/drawable/{name}.xml").read()
    box = re.search(r'viewportWidth="([\d.]+)"', x)[1]
    return f'<svg class="ic" viewBox="0 0 {box} {box}" aria-hidden="true">' + "".join(f'<path d="{d}"/>' for d in re.findall(r'pathData="([^"]+)"', x)) + "</svg>"
OWN = {  # not in the app
    "mail": "M3 5h18a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H3a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1zm1.6 2 7.4 5.6L19.4 7zM4 9v8h16V9l-8 6z",
    "help": "M12 2a10 10 0 1 1 0 20 10 10 0 0 1 0-20zm0 2a8 8 0 1 0 0 16 8 8 0 0 0 0-16zm-1 12h2v2h-2zm1-10a3.6 3.6 0 0 1 3.6 3.6c0 2-2.6 2.5-2.6 4.4h-2c0-2.8 2.6-3 2.6-4.4a1.6 1.6 0 0 0-3.2 0h-2A3.6 3.6 0 0 1 12 6z",
    "pic": "M4 4h16a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2zm0 2v9l4-4 4 4 3-3 5 5V6zm12 1.5a1.7 1.7 0 1 1 0 3.4 1.7 1.7 0 0 1 0-3.4z",
    "people": "M9 11a4 4 0 1 1 0-8 4 4 0 0 1 0 8zm0 2c4 0 7 2 7 5v2H2v-2c0-3 3-5 7-5zm8-2a3 3 0 0 0 0-6v6zm1 2.2c2.4.6 4 2.300 4 4.800v2h-4z",
    "globe": "M12 2a10 10 0 1 1 0 20 10 10 0 0 1 0-20zM4.300 10a8 8 0 0 0 0 4h3a17 17 0 0 1 0-4zm5 0a15 15 0 0 0 0 4h5.400a15 15 0 0 0 0-4zm7.400 0a17 17 0 0 1 0 4h3a8 8 0 0 0 0-4zM9.700 8h4.600C13.800 5.900 12.800 4.400 12 4.100 11.200 4.400 10.200 5.900 9.700 8zm0 8c.5 2.100 1.500 3.600 2.300 3.900.8-.3 1.800-1.800 2.300-3.900z",
}
OWN["shield"] = "M12 2l8 3v6c0 5-3.400 9.200-8 11-4.600-1.800-8-6-8-11V5zm0 2.100L6 6.400V11c0 3.900 2.500 7.200 6 8.800 3.500-1.600 6-4.900 6-8.800V6.400zm-1.100 11.300l-3.300-3.300 1.400-1.400 1.900 1.900 4.100-4.100 1.400 1.400z"
def own(n): return f'<svg class="ic" viewBox="0 0 24 24" aria-hidden="true"><path fill-rule="evenodd" d="{OWN[n]}"/></svg>'

NAV = [("index.html", "Home", ic("ic_tab_home")), ("features.html", "Features", ic("ic_ph_star")), ("screenshots.html", "Screenshots", own("pic")),
       ("whats-new.html", "What's New", ic("ic_soon")), ("guide.html", "Setup", ic("ic_ph_guide")), ("support.html", "Support", own("help")), ("contact.html", "Contact", own("mail")), ("download.html", "Download", ic("ic_download"))]

def page(f, title, desc, body):
    href = lambda h: "./" if h == "index.html" else h
    cur = lambda h: ' aria-current="page"' if h == f else ""
    nav = "\n      ".join(f'<a{" class=" + chr(34) + "get" + chr(34) if n == "Download" else ""} href="{href(h)}"{cur(h)}>{i}{n}</a>' for h, n, i in NAV)
    foot = "\n      ".join(f'<a href="{href(h)}">{n}</a>' for h, n, _ in NAV)
    open("docs/" + f, "w").write(f'''<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{title}</title>
<meta name="description" content="{desc}">
<meta name="theme-color" content="#07272d">
<meta property="og:title" content="{title}">
<meta property="og:description" content="{desc}">
<meta property="og:image" content="{SITE}assets/share.jpg">
<meta property="og:url" content="{SITE}{"" if f == "index.html" else f}">
<meta name="twitter:card" content="summary_large_image">
<link rel="icon" href="assets/icon.svg" type="image/svg+xml">
<link rel="preload" href="assets/anybody.woff2" as="font" type="font/woff2" crossorigin>
<link rel="stylesheet" href="style.css">
<script>document.documentElement.className = "js"</script>
<script src="site.js" defer></script>
<script data-goatcounter="{COUNTER}" async src="https://gc.zgo.at/count.js"></script>
</head>
<body>
<a class="skip" href="#main">Skip to the page</a>
<header class="bar">
  <div class="wrap">
    <a class="brand" href="./"><img src="assets/mark.svg" alt="" width="46" height="46"><span>Ghost Cable <b>TV</b></span></a>
    <button class="menu" type="button" aria-expanded="false" aria-controls="nav"><i></i>Menu</button>
    <nav id="nav" aria-label="Pages">
      {nav}
    </nav>
  </div>
</header>
<main id="main">
{body.strip()}
</main>
<footer>
  <div class="wrap">
    <div>
      <p>Ghost Cable TV is a player. It comes with no channels, films or playlists. The channels, films, teams and artwork in the pictures are made up.</p>
      <p>Free and open source under the <a href="{REPO}/blob/main/LICENSE">GPL-3.0 licence</a>. Based on <a href="https://github.com/majorleeevil/imd-tv">IMD TV</a> by majorleeevil. <a href="{REPO}">Source code</a> and <a href="{REPO}/blob/main/NOTICE">credits</a>.</p>
      <p>This website counts visits with <a href="https://www.goatcounter.com/help/privacy">GoatCounter</a>, without cookies. It doesn't count what you do in the app.</p>
    </div>
    <div class="links">
      {foot}
    </div>
  </div>
</footer>
</body>
</html>
''')

def img(n, alt, cls="", lazy=True):
    w, h = (540, 1080) if n.startswith("phone") else (1440, 810) if n == "tv-guide" else (1280, 720)
    return f'<img{f" class={chr(34)}{cls}{chr(34)}" if cls else ""} src="screenshots/{n}.webp" alt="{alt}" width="{w}" height="{h}"{" loading=" + chr(34) + "lazy" + chr(34) if lazy else ""}>'
def head(t, lead): return f'<div class="pagehead"><div class="wrap"><div><h1>{t}</h1><p class="lead">{lead}</p></div><img src="assets/ghost.webp" alt="" width="1400" height="1008"></div></div>'
def ph(n, alt): return f'<div class="phone">{img(n, alt)}</div>'
def side(l, body): return '<div class="wrap side"><nav class="pills" aria-label="On this page">' + "".join(f'<a href="#{h}">{i}{n}</a>' for h, i, n in l) + f'</nav><div>{body}</div></div>'

# The home page's guide. Each channel is (icon, name, programmes); a programme is (length in half hours, title) and, for the one
# that is shown on the television, (picture, its alt text, what to say about it). Those follow each other, two half hours each.
GUIDE = [("ic_tab_live", "Live TV", [(2, "The full TV guide", "tv-guide", "The TV guide, with the channel playing behind it", "Every channel and what's on, while your channel keeps playing."), (3, "Multi-Watch: several channels at once"), (3, "A backup when a channel stops"), (3, "Catch-up and live pause"), (3, "Search by voice")]),
         ("ic_tab_sports", "SportsHub", [(2, "Calendar"), (2, "Games and scores", "tv-sportshub", "SportsHub with games and scores by league, and a live game playing", "The day's games, and the channels likely to show them."), (2, "Standings and team pages"), (4, "College and smaller leagues"), (4, "Add a game that's missing")]),
         ("ic_tab_movies", "Movies", [(4, "Choose HD or 4K when you press play"), (2, "One poster per film", "tv-movies", "Movies with the categories on the left", "Your categories stay on the left. The HD and 4K copies share a poster."), (3, "Trailers and actor pages"), (3, "Move the subtitles until they match"), (2, "Your own lists")]),
         ("ic_tab_series", "TV shows", [(3, "Skip Intro"), (3, "The next episode, ready to play"), (2, "Season by season", "tv-series", "A TV show's page with seasons, episodes, Shuffle, Trailer and Download", "Pick up where you left off, or let Shuffle choose an episode."), (3, "Save a whole season"), (3, "Kids profiles")]),
         ("ic_tab_radio", "Radio", [(3, "A place of its own"), (5, "Keeps playing while you look around"), (2, "Radio stations", "tv-radio", "The Radio page with one station playing", "The stations in your playlist, apart from the TV channels."), (4, "Sound with the phone locked")]),
         ("ic_tab_recordings", "Save it", [(4, "Record live TV"), (3, "To a USB drive or a folder"), (3, "Recordings past 4 GB"), (2, "Downloads", "tv-downloads", "The Downloads page, with one episode downloading", "Films, episodes and seasons to watch without internet."), (2, "Shows you record by name")])]
def guide():
    out = ""
    for icon, name, shows in GUIDE:
        t = 0; row = ""
        for n, title, *pic in shows:
            put = f'style="--at:{t};--for:{n}" data-at="{t}" data-for="{n}"'
            row += (f'<li {put}><button type="button" aria-pressed="{str(t == 0).lower()}" data-src="screenshots/{pic[0]}.webp" data-alt="{pic[1]}" data-says="{pic[2]}"><span>{title}</span></button></li>' if pic else f'<li {put}><span>{title}</span></li>')
            t += n
        assert t == 14, (name, t)
        out += f'<div class="row"><p>{ic(icon)}<span>{name}</span></p><div class="lane"><ul aria-label="{name}">{row}</ul></div></div>\n'
    return out

digits = f'<span class="say">{CODE}</span>' + "".join(f'<span aria-hidden="true" style="--i:{i}">{c}</span>' for i, c in enumerate(CODE))
def scanned(): return f'<p class="scan">{own("shield")}<span>VirusTotal scanned our download link and it came back clean. <a href="{SCAN}">See the report</a></span></p>'
def apk(): return f'<a class="btn" href="{APK}" data-goatcounter-click="download-apk" data-goatcounter-title="Download button">{ic("ic_download")}Download</a>'
def get(): return f"""<div class="lit">
    <div><h2>Get it on your TV</h2><p>Type this code in the free Downloader app.</p><p class="code">{digits}</p><p><a href="guide.html">Show me step by step</a></p></div>
    <div><h2>Or on your phone</h2><p>For Android phones and tablets.</p>{apk()}<p class="small"><span data-version></span></p></div>
  </div>
  {scanned()}"""

page("index.html", "Ghost Cable TV: IPTV player for Android TV, Fire TV and phones", "A free, open-source IPTV player for Android TV, Google TV, Fire TV and Android phones. Bring your own playlist.", f"""
<div class="hero"><div class="wrap">
  <h1>Your playlist, on <br>a proper TV guide</h1>
  <div class="intro">
    <p class="lead">A free player for Android TV, Google TV, Fire TV and Android phones. Bring your own playlist.</p>
    <div class="actions"><a class="btn" href="download.html">{ic("ic_download")}Get the app</a><a class="btn quiet" href="features.html">See the features</a></div>
    <p class="small"><span data-version></span>Free, with no ads.</p>
  </div>
  <img class="art" src="assets/ghost.webp" alt="A glowing ghost, startled, watching a TV guide on an old television" width="1400" height="1008">
</div></div>
<section class="tv" aria-label="What's in the app"><div class="stage">
  <div class="wrap now"><div class="about" aria-live="polite"><h2>{GUIDE[0][2][0][1]}</h2><p>{GUIDE[0][2][0][4]}</p></div><div class="glass">{img("tv-guide", GUIDE[0][2][0][3], lazy=False)}</div></div>
  <div class="grid"><div class="wrap"><div class="row times"><p></p><div class="lane"><ul aria-hidden="true"></ul></div></div>
{guide()}<i class="line"></i></div></div>
</div></section>
<section class="own"><div class="wrap">
  <h2>No hardcoded links. <br>Unlimited accounts.</h2>
  <p class="lead">No playlists or channel links are built into the app, so you decide what goes in it. Add as many different accounts as you want, use them side by side, and remove any of them whenever you like.</p>
</div></section>
<section class="pocket"><div class="wrap">
  <div><h2>The same app, in your pocket</h2><p class="lead">Laid out for your thumb. Lock the screen and the sound keeps playing.</p><div class="actions"><a class="btn quiet" href="screenshots.html#phone">See it on a phone</a></div></div>
  <div class="trio">{ph("phone-live", "Live TV on a phone")}{ph("phone-guide", "The TV guide on a phone")}{ph("phone-movies", "Movies on a phone")}</div>
</div></section>
<section><div class="wrap">{get()}</div></section>""")

def part(id, t, p, items, pic, alt): return f"""<article id="{id}"><h2>{t}</h2><p class="lead">{p}</p>{img(pic, alt, "shot")}<ul>{"".join(f"<li>{x}</li>" for x in items)}</ul></article>
"""
REST = [("Cast to a Chromecast", "Start on your phone or computer, and go on watching on the TV."), ("Your phone as the remote", "Scan a code with any phone, iPhone too. Nothing to install."), ("Night Mode", "Quiet voices louder, loud moments softer."), ("Playlists and servers", "Xtream Codes, M3U, Stalker, Plex, Jellyfin, Emby, Stremio and network shares."), ("As many accounts as you want", "Add or remove different accounts at any time."), ("No hardcoded links", "No playlists or channel links are built in."), ("A backup address", "When a provider's address stops answering, the app switches to the second one you gave it."), ("Address lookup (DNS)", "If your internet can't find a provider's server, the app asks Cloudflare or Google."), ("A VPN for each playlist", "Add your own WireGuard file. If the VPN stops, the playlist stops too."), ("Two players in one", "ExoPlayer starts channels fast. libmpv steps in for anything it can't play."), ("Subtitle Timing", "Move subtitles earlier or later until they match."), ("Remembers your choices", "Sound and subtitle language are kept for each TV show, movie and channel."), ("Check Channels and Movies", "Tests your channels, or the movies of a category, and marks each one 4K, FHD, HD, SD or not working."), ("No black screen between channels", "The last picture stays until the next channel starts."), ("Play a Link", "Play one address without adding a playlist, and keep the ones you like in your own list."), ("Radio", "The radio stations in your playlist have their own place. They play on while you look around."), ("Voice search", "Find channels, movies and TV shows by speaking."), ("Sound with the screen off", "Keep listening with your phone locked."), ("Tells you about updates", "The app says when a new version is out."), ("14 languages", "Including Spanish, French, German and Japanese."), ("Nine themes", "Ghost Glass is the one in the pictures.")]
page("features.html", "Features of Ghost Cable TV", "TV guide, SportsHub, movies and TV shows, recording, downloads, profiles and more.", head("Features", "Everything here is in the free app. There is no paid version.") + "<section>" + side([("live", ic("ic_ph_guide"), "Live TV"), ("sport", ic("ic_tab_sports"), "SportsHub"), ("films", ic("ic_tab_movies"), "Movies and shows"), ("later", ic("ic_tab_recordings"), "Watch it later"), ("profiles", own("people"), "Profiles"), ("rest", ic("ic_ph_star"), "And the rest")],
    part("live", "Live TV and the guide", "A full TV guide with the channel still playing behind it.", ["Uses your playlist's own guide, and any guide links you add", "Free guides by country, and one page to fix channels that have none", "Catch-up and live pause, where your provider supports them", "Multi-Watch: several channels at once", "Switches to a backup channel when one stops working"], "tv-guide", "The TV guide, with the channel playing behind it") +
    part("sport", "SportsHub", "The day's games and scores, with the channels likely to show them.", ["Football, American football, basketball, ice hockey, baseball, rugby, cricket, motorsport and more", "Calendar, standings and team pages", "College and smaller leagues, and “Missing a game?” to add others"], "tv-sportshub", "SportsHub with games and scores by league") +
    part("films", "Movies and TV shows", "HD, 4K and other copies of a film share one poster. Press play and choose.", ["Your categories stay beside the posters", "Skip Intro, and a “playing next” button you can turn off", "Trailers, and actor pages", "File Info: resolution, HDR, sound and size before you play", "Discover, for when you can't decide", "Shuffle, for a random episode", "Your own lists, such as “For the weekend”"], "tv-movies", "Movies with the categories on the left") +
    part("later", "Watch it later", "Record live TV, or download films, an episode or a whole season.", ["Save to the device, a USB drive or a folder you choose", "Recordings can run past the 4 GB limit of many USB drives", "Send them to your own Google Drive", "Old recordings can shrink to about half their size"], "tv-downloads", "The Downloads page, with one episode downloading") +
    part("profiles", "One for everyone at home", "Each profile has its own favourites and history.", ["Kids profiles show only the categories you pick", "Parental lock with a PIN"], "tv-profiles", "Choosing who is watching: Main or Kids") +
    '<article id="rest"><h2>And the rest</h2><dl>' + "".join(f"<div><dt>{t}</dt><dd>{p}</dd></div>" for t, p in REST) + "</dl></article>") + f'</section>\n<section><div class="wrap">{get()}</div></section>')

def wall(l, cls=""): return f'<div class="wall {cls}">' + "".join(f'<a href="screenshots/{n}.webp">{img(n, alt)}{cap}</a>\n' for n, cap, alt in l) + "</div>"
page("screenshots.html", "Screenshots of Ghost Cable TV", "Ghost Cable TV on a TV and on a phone.", head("Screenshots", 'Tap a picture to see it large. <a href="#phone">Go to the phone ones</a>') + f'''
<section><div class="wrap"><h2 id="tv">On a TV</h2>{wall([("tv-guide", "TV guide", "The TV guide, with the channel playing behind it"), ("tv-sportshub", "SportsHub", "SportsHub with games and scores by league"), ("tv-movies", "Movies", "Movies with the categories on the left"), ("tv-quality", "Choose the quality", "A pop-up asking which quality to play"), ("tv-series", "TV shows", "A TV show's page with seasons and episodes"), ("tv-on-soon", "On Soon", "What just started or starts soon, by kind"), ("tv-lists", "Your own lists", "A list called For the weekend at the top of Movies"), ("tv-profiles", "Profiles", "Choosing who is watching: Main or Kids"), ("tv-download", "Save an episode or a season", "A menu to download one episode or the whole season"), ("tv-downloads", "Downloads", "The Downloads page, with one episode downloading"), ("tv-subtitle-timing", "Subtitle Timing", "A menu over a film to show its subtitles earlier or later"), ("tv-on-demand", "Movies, TV shows, or help choosing", "A pop-up asking for Movies or TV Shows, with Help Me Choose below"), ("tv-discover", "Discover", "Five films that fit the answers"), ("tv-check-channels", "Check Channels", "Each channel marked 4K, FHD, HD, SD or not working"), ("tv-up-next", "Up Next", "A small pop-up with the next episode and Play Now"), ("tv-radio", "Radio", "The Radio page with one station playing"), ("tv-radio-station", "A radio station", "A radio station with the song it plays")])}</div></section>
<section><div class="wrap"><h2 id="phone">On a phone</h2>{wall([("phone-home", "Home", "Home on a phone"), ("phone-live", "Live TV", "Live TV on a phone"), ("phone-guide", "TV guide", "The TV guide on a phone"), ("phone-movies", "Movies and TV shows", "Movies on a phone"), ("phone-film", "Film page", "A film page on a phone, with Play and Download"), ("phone-downloads", "Downloads", "Downloads on a phone"), ("phone-discover", "Discover", "Five films picked by Discover, on a phone"), ("phone-radio", "Radio", "Radio stations on a phone"), ("phone-radio-station", "A radio station", "A radio station on a phone, with the song it plays")], "ph")}</div></section>
<dialog aria-label="Screenshot"><img src="data:," alt=""><div class="row"><p></p><button class="btn quiet" type="button" data-prev>Back</button><button class="btn quiet" type="button" data-next>Next</button><button class="btn" type="button" data-close>Close</button></div></dialog>''')

def md(s): return re.sub(r"`(.+?)`", r"\1", re.sub(r"\*\*(.+?)\*\*", r"<strong>\1</strong>", html.escape(s, quote=False)))
log = [(v, [md(x) for x in re.findall(r"^- (.+)$", b, re.M)]) for v, b in re.findall(r"^## (\S+)\n(.*?)(?=^## |\Z)", open("CHANGELOG.md").read(), re.M | re.S)]
page("whats-new.html", "What's new in Ghost Cable TV", "What changed in each version of Ghost Cable TV.", head("What's New", "The app tells you when a new version is out.") + '\n<section><div class="wrap">\n' +
     "".join(f'<article class="ver"><h2>{v}</h2><ul>{"".join(f"<li>{x}</li>" for x in l)}</ul></article>\n' for v, l in log[:8]) +
     f'<p><a href="{REPO}/blob/main/CHANGELOG.md">Older versions</a></p></div></section>')

page("download.html", "Download Ghost Cable TV", "Install Ghost Cable TV on Fire TV, Android TV, Google TV, an Android phone, Windows, Linux or a Mac.", head("Download", "For Android 7.1 or newer: Fire TV, Android TV, Google TV, phones and tablets. There are versions for <a href=\"#computer\">Windows, Linux and the Mac</a> too.") + f"""
<section><div class="wrap"><div class="lit">
  <div><h2>On your TV</h2><p>Type this code in the Downloader app. It always gets the newest version.</p><p class="code">{digits}</p>
    <ol class="steps"><li>Install the free <strong>Downloader</strong> app by AFTVnews from your TV's app store.</li><li>Open it, type <strong>{CODE}</strong> and press <strong>Go</strong>.</li><li>Open the download. If your TV asks, allow installs from Downloader.</li><li>Open Ghost Cable TV and choose <strong>TV</strong>.</li></ol><p><strong>Older Fire TV Sticks work too,</strong> if they run Downloader and have Fire OS 6 or newer. <a href="guide.html#before">Check yours</a></p></div>
  <div><h2>On your phone or tablet</h2><p>Android only. There is no iPhone version.</p>{apk()}<p class="small"><span data-version></span></p>
    <ol class="steps"><li>Tap the button above on the phone.</li><li>Open the downloaded file. If the phone asks, allow installs from your browser.</li><li>Open Ghost Cable TV and choose <strong>Phone or Tablet</strong>.</li></ol><p><a href="{REPO}/releases">All versions</a></p></div>
</div>
{scanned()}</div></section>
<section><div class="wrap"><h2 id="computer">On a computer</h2><p class="lead">On 64-bit Windows and Linux you get live TV, the guide, radio, SportsHub, movies, TV shows, recording, casting, Multi-Watch, a VPN for a playlist, sync with your TV and profiles, but not everything in the Android app yet.</p><div class="lit">
  <div><h3>Windows 10 and 11</h3><a class="btn" href="{PC}windows.exe" data-goatcounter-click="download-windows" data-goatcounter-title="Windows">{ic("ic_download")}Windows</a>
    <ol class="steps"><li>Open the downloaded file.</li><li>Windows may say it doesn't know the app. Choose <strong>More info</strong>, then <strong>Run anyway</strong>.</li><li>Open Ghost Cable TV from the Start menu.</li></ol></div>
  <div><h3>Linux</h3><div class="actions"><a class="btn" href="{PC}linux.deb" data-goatcounter-click="download-linux-deb" data-goatcounter-title="Ubuntu, Mint, Debian">{ic("ic_download")}Ubuntu, Mint, Debian</a><a class="btn quiet" href="{PC}linux.tar.gz" data-goatcounter-click="download-linux-tar" data-goatcounter-title="Other Linux">{ic("ic_download")}Other Linux</a></div>
    <p><strong>Ubuntu, Mint or Debian:</strong> open the file with your software store and install it.</p><p><strong>Any other Linux:</strong> install VLC first, unpack the file, and open ghost-cable-tv in its folder.</p></div>
  <div><h3>Mac</h3><a class="btn" href="{PC}mac.dmg" data-goatcounter-click="download-mac" data-goatcounter-title="Mac">{ic("ic_download")}Mac</a>
    <ol class="steps"><li>You need macOS 14.4 or newer. Open the download and drag Ghost Cable TV to Applications.</li><li>Open it. The first time, macOS stops it: choose <strong>Done</strong>.</li><li>Open <strong>System Settings</strong>, then <strong>Privacy &amp; Security</strong>, scroll down and choose <strong>Open Anyway</strong>.</li></ol><p class="small">This is the first version: live TV, movies and TV shows. The guide, radio, SportsHub and recording are not in it yet.</p></div>
</div></div></section>
<section><div class="wrap two"><div><h2>Then add your playlist</h2><p class="lead">No links are hardcoded in the app, so you need a playlist or a login from a provider. Add as many different accounts as you want, and remove them at any time.</p><div class="actions"><a class="btn quiet" href="guide.html">Setup with pictures</a><a class="btn quiet" href="{SHOP}">Playlists at GhostCable.vip</a></div></div>
  <ol class="steps"><li>Choose <strong>Xtream Codes</strong>, <strong>M3U</strong> or another kind.</li><li>Type your details, or scan the QR code and type them on your phone.</li><li>Wait for the first load. A big playlist can take a few minutes.</li></ol>
</div></section>""")

def q(s, a): return f"<details><summary>{s}</summary><p>{a}</p></details>\n"
def steps(*l, start=1): return (f'<ol class="steps" start="{start}" style="counter-reset: s {start - 1}">' if start > 1 else '<ol class="steps">') + "".join(f"<li>{x}</li>" for x in l) + "</ol>"
def beside(l, n, alt): return f'<div class="beside">{l}{ph(n, alt)}</div>'
page("guide.html", "How to set up Ghost Cable TV", "Step by step: get the Downloader app, type the code, install Ghost Cable TV, add your playlist, an extra TV guide and a VPN.", head("Setup guide", "From an empty TV to your first channel, one step at a time.") + "<section>" + side([
    ("before", own("help"), "Before you start"), ("downloader", ic("ic_download"), "Get Downloader"), ("code", ic("ic_tab_search"), "Type the code"), ("install", ic("ic_tab_live"), "Install it"), ("playlist", ic("ic_ph_guide"), "Add a playlist"), ("epg", ic("ic_soon"), "Extra TV guide"), ("vpn", own("shield"), "Add a VPN"), ("drive", ic("ic_download"), "Google Drive"), ("phone", ic("ic_ph_phone"), "On a phone")], f"""
<article id="before"><h2>Before you start</h2><p class="lead">You need three things.</p>
<ul class="plain"><li><strong>A TV or box that runs Android 7.1 or newer:</strong> most Fire TVs, Android TV or Google TV.</li><li><strong>A playlist.</strong> The app has no channels of its own. Your provider gives you a login or a link. If you're looking for one, visit <a href="{SHOP}">GhostCable.vip</a>.</li><li><strong>A phone on the same Wi-Fi.</strong> You can do without, but typing is much easier on it.</li></ul>
<p class="lead"><strong>Got an older Fire TV Stick? It can use Ghost Cable TV too,</strong> as long as it runs the AFTVnews Downloader app and has Fire OS 6 or newer. That includes the first 4K stick from 2018, and the Lite and 3rd generation from 2020.</p>
<div class="asks">{q("How do I check my Fire TV Stick?", "Open Settings, My Fire TV, About, and choose your stick. Fire OS 6, 7, 8 or higher is fine. Fire OS 5 is too old: that's the first two sticks, from 2014 and 2016. Ghost Cable TV won't install on those, even if Downloader opens.")}{q("Which new Fire TV Sticks can't install it?", "The ones that run Vega OS, which has no Downloader and doesn't open Android apps: the Fire TV Stick 4K Select, the 2026 Fire TV Stick HD and the 3rd generation Fire TV Stick 4K. About shows the words Vega OS.")}</div></article>

<article id="downloader"><h2>Get the Downloader app</h2><p class="lead">Downloader is a free app by AFTVnews. It fetches Ghost Cable TV for you.</p>
{steps("On your TV's home screen, open the search. On Fire TV it's under <strong>Find</strong>. On Google TV and Android TV, open the <strong>Play Store</strong>.", "Search for <strong>Downloader</strong> and pick the orange one by <strong>AFTVnews</strong>.", "Choose <strong>Download</strong> or <strong>Install</strong>, then open it.", "If it asks to use your files, choose <strong>Allow</strong>. It needs that to save the download.")}</article>

<article id="code"><h2>Type the code</h2><p class="lead">The code always gets the newest version.</p>
<div class="lit one"><div><p>In Downloader, choose the box on the Home page and type</p><p class="code">{digits}</p><p>Then press <strong>Go</strong> and wait. The download starts by itself.</p></div></div></article>

<article id="install"><h2>Install Ghost Cable TV</h2><p class="lead">The first time, your TV asks if Downloader may install apps. That's normal for any app from outside the store.</p>
{steps("When the download finishes, choose <strong>Install</strong>.", "If your TV says it isn't allowed, choose <strong>Settings</strong> in that message and turn on the switch next to <strong>Downloader</strong>.", "Press Back and choose <strong>Install</strong> again.", "Choose <strong>Done</strong>. Downloader then offers to delete the file it fetched. Choose <strong>Delete</strong>: you don't need it any more.", "Open <strong>Ghost Cable TV</strong> from your apps and choose <strong>TV</strong>.")}
<div class="asks">{q("The message has no Settings button (Fire TV)", "Open Settings, My Fire TV, Developer Options, Install Unknown Apps, and turn on Downloader. No Developer Options there? Open About, move to your device's name and press OK seven times. If Downloader is missing from the list, check for a system update under About.")}{q("The message has no Settings button (Google TV and Android TV)", "Open Settings, Apps, Security &amp; Restrictions, Unknown Sources, and turn on Downloader. The names differ a little from one maker to another. On some TVs this is under Privacy.")}</div></article>

<article id="playlist"><h2>Add your playlist</h2><p class="lead">Ghost Cable TV opens on this page. Type with your phone, or with the remote.</p>
{img("tv-setup-welcome", "The welcome page, with a code to scan on the right", "shot")}
<h3>With your phone</h3>
{beside(steps("Scan the code <strong>on your own TV</strong> with your phone's camera and open the link. The code in our picture doesn't lead anywhere.", "Choose the kind of playlist and fill in what your provider gave you.", "Tap <strong>Send to TV</strong>.", "On the TV, check the details and press <strong>Save</strong>."), "phone-setup-playlist", "The form on the phone, with an address, a username and a password")}
<h3>With the remote</h3>
{steps("Choose <strong>Enter with the Remote</strong>.", "At the top, pick <strong>Xtream</strong> if you have a username and password, or <strong>M3U</strong> if you have one long link.", "Fill in the boxes. You can leave the optional ones empty.", "Move down past VPN and press <strong>Save</strong>.")}
{img("tv-setup-form", "The Add Playlist page, filled in with an example login", "shot")}
<p class="after">A big playlist can take a few minutes to load. The app may ask which countries you want, which theme and which favourites, and then you can watch. To add another playlist later, open Settings, Playlists &amp; Servers, Playlists, <strong>Add Playlist</strong>.</p></article>

<article id="epg"><h2>Add an extra TV guide (EPG)</h2><p class="lead">You can skip this if your guide is full. Most playlists bring their own. Add another when channels say they have no guide.</p>
<p>You can use as many guides as you like. Each playlist has its own, and they add to each other: an extra guide fills the channels your provider's guide leaves empty.</p>
<h3>With a guide link</h3>
<p>Your provider or a guide website can give you one. It's a web address for an <strong>XMLTV</strong> guide, and often ends in .xml or .xml.gz.</p>
{steps("On the TV, open Settings, <strong>TV Guide (EPG)</strong>.", "Choose <strong>Add a Guide With Your Phone</strong>, scan the code on your TV and paste the link. You can send several at once, one per line. To type with the remote instead, choose <strong>Add a Guide</strong>.", "The guide starts downloading by itself. A big one can take a few minutes.", "Your guide is in the list under <strong>Your Guides</strong>. It says <strong>Working</strong>, and how many channels use it.")}
<h3>With a free guide</h3>
{steps("No link? In Settings, TV Guide (EPG), choose <strong>Free Guides by Country</strong>.", "Turn on the ones under <strong>Suggested for This Playlist</strong>, or pick your country. Only take what you need: each one is downloaded with every guide update.")}
<p>These come from epgshare01, a free website run on donations.</p>
<h3>If something is still wrong</h3>
<div class="asks">{q("Some channels still have no guide", "In Settings, TV Guide (EPG), choose <strong>Fix Missing Guides</strong>. It lists the channels without a guide and the closest matches it found, so you can pick the right one.")}{q("Every show is at the wrong time", "In Settings, TV Guide (EPG), choose <strong>Guide Time Offset</strong> and move the guide by the hours it's off. If only one guide is wrong, choose that guide under Your Guides and change its Time Offset.")}{q("A guide says Problem", "The link didn't answer or isn't a guide. Check it for typing mistakes, or try again later. To take it away, choose it and then Remove. Your other guides keep working.")}{q("Can I do this on a phone or computer?", "On a phone, open Settings, All Settings, TV Guide (EPG). It's the same there. On Windows and Linux, open Settings, press the pencil next to your playlist, and put one link in the TV guide box.")}</div></article>

<article id="vpn"><h2>Add a VPN</h2><p class="lead">You can skip this. With a VPN, your internet company can't see which server your playlist comes from.</p>
<h3>Get the file from your VPN</h3>
<p style="margin-top:.8rem">No VPN yet? Order <a href="{SHOP}/p/veil-vpn">Veil VPN in our store</a>. It comes with the WireGuard file, so you can go straight to the next part.</p>
<p style="margin-top:1rem">With another VPN:</p>
{steps("You need a VPN that gives you a <strong>WireGuard file</strong> or an <strong>OpenVPN file</strong>. Both work. If you can choose, take WireGuard: it's usually faster. Proton VPN and Surfshark offer both, for example. A VPN that only has its own app won't work here.", "On your phone, sign in on the VPN's website and look for <strong>WireGuard</strong>, <strong>OpenVPN</strong> or <strong>manual setup</strong>.", "Pick a country and download the file. Its name ends in <strong>.conf</strong> (WireGuard) or <strong>.ovpn</strong> (OpenVPN).", "For OpenVPN, also look for a <strong>username and password</strong> on that page. They're often not the ones you sign in to the website with.")}
<h3>Put it in the app</h3>
{steps("On the TV, open Settings, Playlists &amp; Servers, Playlists, then your playlist. Choose <strong>VPN</strong>. You can also do it while adding a playlist: VPN is just above Save.")}
{img("tv-setup-settings", "A playlist's page in Settings, with VPN in the middle", "shot")}
{img("tv-setup-vpn", "The VPN page, with a code to scan", "shot")}
{beside(steps("Scan the code on the VPN page with your phone.", "Tap <strong>Choose File</strong> and pick the file. Or paste its text into the box. If your VPN gave you a username and password for OpenVPN, fill them in too.", "Tap <strong>Send to TV</strong>.", "The TV tries it at once. When it says <strong>Connected</strong> in green, press Back. If you were adding a playlist, press <strong>Save</strong> now.", start=2), "phone-setup-vpn", "The page on the phone for choosing a VPN file")}
<ul class="plain after"><li><strong>Only this playlist uses the VPN.</strong> Other playlists and other apps don't.</li><li><strong>If the VPN stops, the playlist stops too.</strong> It never goes around the VPN. To play without it, choose Off.</li><li><strong>If it connects but nothing loads,</strong> your provider may block VPNs. Try a file for another country.</li><li><strong>Keep the file to yourself.</strong> It holds the key to your VPN account.</li></ul></article>

<article id="drive"><h2>Save to Google Drive</h2><p class="lead">You can skip this. It lets recordings, movies, TV shows and backups go to your own Google Drive.</p>
<p>Ghost Cable TV has no Google details built in. You make your own, once, for free. They stay locked on your device and we never see them. It takes about ten minutes on a phone.</p>
<h3>Make your Google details</h3>
{steps("On your phone, open <a href=\"https://console.cloud.google.com/projectcreate\">console.cloud.google.com</a> and sign in with your Google account. Name the project <strong>My TV</strong> and choose <strong>Create</strong>. You don't need to add a payment card.", "Open the <a href=\"https://console.cloud.google.com/apis/library/drive.googleapis.com\">Google Drive API page</a>, check that <strong>My TV</strong> is chosen at the top, and choose <strong>Enable</strong>.", "Open the <a href=\"https://console.cloud.google.com/auth/overview\">Google Auth Platform page</a> and choose <strong>Get started</strong>. Give it a name, pick your email address, choose <strong>External</strong>, and fill in your email address again.", "On that page, open <strong>Audience</strong> and choose <strong>Publish app</strong>. Without this, Google signs your TV out every seven days.", "Open <strong>Clients</strong>, choose <strong>Create client</strong>, and as the type pick <strong>TVs and Limited Input devices</strong>. Choose <strong>Create</strong>.", "Google now shows a <strong>Client ID</strong> and a <strong>Client secret</strong>. Leave this page open: you need both in a moment.")}
<h3>Put them in the app</h3>
{steps("On the TV, open Settings, Backup &amp; Sync, <strong>Google Drive</strong>, and choose <strong>Use Your Phone</strong>.", "Scan the code on your TV, paste the Client ID and the Client Secret, and send them.", "On the TV, choose <strong>Connect Google Drive</strong>. It shows a code: type it on your phone at the address on the TV, and allow it.", "Choose what to save there: backups on this page, recordings and movies with <strong>Save to Google Drive</strong> just below.", start=7)}
<div class="asks">{q("Publish app is grey", "Open Branding on the same page and fill in everything marked as required, then try again. If it stays grey, open Audience, add your own email address under Test users, and carry on. You then have to connect again every seven days.")}{q("Google says it hasn't verified this app", "That's because the app there is your own. Choose Advanced, and go on.")}{q("It says the details aren't accepted", "Copy both again, without a space before or after. Check that the type is TVs and Limited Input devices: another type doesn't work on a TV.")}{q("What can the app see in my Drive?", "Only the files it made itself. To stop, choose Disconnect Google Drive, then Forget My Google Details. Your files stay in your Drive.")}</div></article>

<article id="phone"><h2>On an Android phone or tablet</h2><p class="lead">No Downloader and no code. There is no iPhone version.</p>
{steps(f'On the phone, tap this button: <br>{apk()}', "Open the downloaded file. If the phone asks, allow installs from your browser, go back and choose <strong>Install</strong>.", "Open Ghost Cable TV and choose <strong>Phone or Tablet</strong>.", "Choose the kind of playlist, fill in the boxes and tap <strong>Add Playlist</strong>.", "For a VPN, tap <strong>VPN</strong> on that same page, then <strong>Add a VPN file</strong>. Later, you find it by tapping your playlist in Settings.")}</article>
""") + f"""</section>
<section><div class="wrap"><h2>Stuck on a step?</h2><p class="lead">Tell us which one, and what your TV says. Never share your playlist link, username, password or VPN file.</p>
<div class="actions"><a class="btn" href="{CHAT}">{ic("ic_ph_chat")}Ask in the chat</a><a class="btn quiet" href="support.html">More answers</a></div></div></section>""")

page("support.html", "Support for Ghost Cable TV", "Answers to common questions about installing and using Ghost Cable TV.", head("Support", f'Start with the answers below. If yours isn\'t here, <a href="{CHAT}">ask in the chat</a>.') + '<section>' + side([("install", ic("ic_download"), "Installing"), ("playlists", ic("ic_tab_live"), "Playlists"), ("vpn", own("shield"), "VPN"), ("guide", ic("ic_ph_guide"), "Guide and sport"), ("layout", ic("ic_ph_phone"), "Layout")], f'''<h2 id="install">Installing and updating</h2>
{q("My TV says it blocked the install", "Fire TV and Android TV block apps from outside their store until you allow it. When the message appears, choose Settings and turn on the switch next to Downloader, then open the download again.")}{q("How do I update?", f"The app tells you when a new version is out, and you can install it from there. You can also type the Downloader code {CODE} again. Your playlists and settings stay.")}{q("Is there an iPhone, Samsung or LG version?", "No. It runs on Android only: Fire TV, Android TV, Google TV, and Android phones and tablets.")}
<h2 id="playlists">Playlists and channels</h2>
{q("Does it come with channels?", f'No. No playlists or channel links are hardcoded in the app. It plays only what you add. If you\'re looking for playlists and services, visit <a href="{SHOP}">GhostCable.vip</a>.')}{q("Can I use more than one account?", "Yes, as many as you want. Open Settings and choose Add Playlist for each one. To remove one, open it in Settings and choose Delete Playlist. That also removes its channels and favourites from the app.")}{q("My playlist won't load", "Check the address, username and password for typing mistakes. Scanning the QR code and typing on your phone makes that easier. If they're right, ask your provider whether your login is active and how many devices it allows at once.")}{q("A channel won't play", "Try another channel. If only one fails, the problem is usually at the provider. If many fail, change the player in Settings, and tell us in the chat which kind of channel it is.")}
<h2 id="address">Provider addresses</h2>
{q("My provider gave me a second address. Where does it go?", "Open the playlist in Settings, choose Edit and fill in Backup Address. When the first address doesn't answer, the app uses the second one and tries the first again after five minutes.")}{q("My playlist works on mobile data but not on my home internet", "Your internet company may not find your provider's server. The app then asks Cloudflare and Google by itself. If it still doesn't work, open Settings, App, Address Lookup (DNS) and choose Cloudflare or Google. If that doesn't help either, the server itself may be blocked, and a VPN can help.")}
<h2 id="vpn">VPN</h2>
{q("How do I use a VPN?", "Open the playlist in Settings and choose VPN, then add your WireGuard file (.conf) or OpenVPN file (.ovpn). You get it from your VPN's website. No VPN yet? <a href=\"https://ghostcable.vip/p/veil-vpn\">Veil VPN, in our store</a>, comes with it. Only that playlist uses the VPN. On a Windows computer, only WireGuard files work. <a href=\"guide.html#vpn\">See every step</a>.")}{q("My playlist stopped working with the VPN on", "Choose Test the VPN on the same page. If it connects, your provider may block VPNs: try a file for another country or city. If it doesn't connect, get a new file from your VPN. The playlist never goes around the VPN, so choose Off to play without it.")}
<h2 id="guide">Guide, sport and subtitles</h2>
{q("Some channels have no TV guide", "Open Settings, then TV Guide (EPG). On a phone, choose All Settings first. Fix Missing Guides lists those channels, and Match All links the ones it is sure about. If there is no match, turn on your country under Free Guides by Country. You can also hold OK on a channel (press and hold on a phone) and choose “Use Guide From…”.")}{q("A game is missing from SportsHub", "Open SportsHub, pick the sport and choose “Missing a game?” to add more competitions. Some leagues need your own free key from TheSportsDB, which you can add in Settings.")}{q("Subtitles don't match the speech", "While the film plays, open the Subtitles menu and choose Subtitle Timing.")}
<h2 id="layout">Changing the layout</h2>
{q("I chose TV instead of phone, or the other way round", "You can change it in Settings at any time.")}
''') + f'''</section>
<section><div class="wrap"><h2>Still stuck?</h2><p class="lead">Tell us your device, the app version (Settings, About) and what happened. Never share your playlist link, username, password or VPN file.</p>
<div class="actions"><a class="btn" href="{CHAT}">{ic("ic_ph_chat")}Ask in the chat</a><a class="btn quiet" href="{REPO}/issues">Report a bug</a></div></div></section>''')


page("contact.html", "Contact Ghost Cable TV", "Reach Ghost Cable TV by chat or on GitHub.", head("Contact", "For help, ideas, or to say hello.") + f"""
<section><div class="wrap"><div class="lit">
  <div><h2>Join the chat</h2><p>The quickest way: questions, suggestions and playlists. It's on Cipherline.</p><a class="btn" href="{CHAT}">{ic("ic_ph_chat")}Join the chat</a></div>
  <div><p class="care">The chat and GitHub are open to others. Never post your playlist link, username or password there.</p></div>
</div></div></section>
<section><div class="wrap two">
  <div><h2>Bugs and ideas</h2><p class="lead">Write them down on GitHub, where others can add to them. You need a free GitHub account.</p><div class="actions"><a class="btn quiet" href="{REPO}/issues">Open GitHub</a></div></div>
  <div><h2>Playlists and services</h2><p class="lead">The app has no channels of its own. See what's available on our other site.</p><div class="actions"><a class="btn quiet" href="{SHOP}">Visit GhostCable.vip</a></div></div>
</div></section>""")
