#!/usr/bin/env python3
"""Maakt een verzonnen thuismap voor de beelden op de site: site-files.py map.

Elk bestand is een APFS-kopie van hetzelfde blok van 250 MB. Zo telt de app tientallen gigabytes, terwijl er op de schijf
bijna niets bij komt. Alle namen zijn verzonnen.
"""
import os, subprocess, sys, time

home = os.path.abspath(sys.argv[1])
if os.path.exists(home):
    sys.exit(f"{home} bestaat al. Haal die map eerst zelf weg.")
os.makedirs(home)
source = home + ".blok"
with open(source, "wb") as out:
    for _ in range(250):
        out.write(os.urandom(1_000_000))
now = time.time()
made = 0


def put(path, gigabytes, days, same=False):
    """Zoveel bestanden van 250 MB als nodig is. Met same zijn het echte, dubbele bestanden."""
    global made
    count = max(1, round(gigabytes * 4))
    for n in range(count):
        name, extension = os.path.splitext(path)
        full = os.path.join(home, path if count == 1 else f"{name}-{n + 1:02}{extension}")
        os.makedirs(os.path.dirname(full), exist_ok=True)
        subprocess.run(["cp", source, full] if same else ["cp", "-c", source, full], check=True)
        if not same:
            made += 1
            with open(full, "ab") as out:
                out.write(b"." * made)
        os.utime(full, (now - days * 86400,) * 2)


def text(path, content, days=120):
    full = os.path.join(home, path)
    os.makedirs(os.path.dirname(full), exist_ok=True)
    with open(full, "w") as out:
        out.write(content)
    os.utime(full, (now - days * 86400,) * 2)


def app(name, identifier, gigabytes):
    put(f"Applications/{name}.app/Contents/MacOS/{name}", gigabytes, 90)
    text(f"Applications/{name}.app/Contents/Info.plist", '<?xml version="1.0"?><plist version="1.0"><dict>'
         f"<key>CFBundleIdentifier</key><string>{identifier}</string></dict></plist>")


put("Movies/Norway trip/day.mov", 14, 410)
put("Movies/Exports/birthday.mp4", 5, 530)
put("Pictures/Archive/shoot.tiff", 7, 300)
put("Music/Recordings/session.wav", 3, 250)
put("Documents/Scans/archive.zip", 2, 700)
put("Downloads/linux-desktop.iso", 2, 240)
put("Downloads/installer.dmg", 1.5, 200)
put("Movies/Exports/holiday-final.mov", 0.25, 410, same=True)
put("Downloads/holiday-final.mov", 0.25, 40, same=True)
put("Documents/holiday-final copy.mov", 0.25, 60, same=True)
for name, modules, build in (("web-shop", 3, 2), ("photo-site", 2, 1), ("recipe-app", 1.5, 1)):
    text(f"Projects/{name}/package.json", '{"name": "%s"}' % name)
    text(f"Projects/{name}/package-lock.json", '{"lock": "%s"}' % name)
    put(f"Projects/{name}/node_modules/library/bundle.js", modules, 120)
    put(f"Projects/{name}/.next/cache/pack.bin", build, 120)
text("Projects/chatbot/requirements.txt", "torch==2.9.0\n")
put("Projects/chatbot/.venv/lib/python3.12/site-packages/torch/lib/torch.dylib", 4, 90)
put("Library/Developer/Xcode/DerivedData/Weather-bwqhzx/Build/app.o", 6, 35)
put("Library/Developer/CoreSimulator/Devices/1A2B/data/image.bin", 5, 100)
put(".cache/huggingface/hub/models--example--speech-large/blobs/a", 5, 120)
put(".lmstudio/models/example/chat-8b/model.gguf", 5, 60)
put(".npm/_cacache/content-v2/a", 3, 5)
put("Library/Caches/Homebrew/downloads/a.tar.gz", 2, 90)
put("Library/Containers/com.docker.docker/Data/vms/0/data/Docker.raw", 9, 2)
app("Film Studio", "com.example.film", 3)
app("Sound Lab", "com.example.sound", 2)
app("Notebook", "com.example.notebook", 0.5)
app("Map Reader", "com.example.maps", 0.75)
put("Library/Application Support/Film Studio/Projects/a", 4, 420)
put("Library/Caches/com.example.film/render", 2.5, 410)
put("Library/Application Support/Sound Lab/Sounds/a", 3, 250)
os.remove(source)
print(f"Klaar: {home}")
