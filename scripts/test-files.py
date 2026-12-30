#!/usr/bin/env python3
"""Maakt een nagebootste thuismap in testbestanden/mac, met passende bestanden op de NAS en de back-up.

De map testbestanden wordt door git genegeerd. Het script raakt niets daarbuiten aan en overschrijft geen bestaande testmap.
"""
import os, shutil, subprocess, sys, time

base = os.path.abspath(sys.argv[1])
mac = os.path.join(base, "mac")
nas, backup = (sys.argv[2], sys.argv[3]) if len(sys.argv) > 3 else (os.path.join(base, "nas"), os.path.join(base, "backup"))
if os.path.exists(mac):
    sys.exit(f"{mac} bestaat al. Haal die map eerst zelf weg.")
now = time.time()


def write(root, path, megabytes, days=30, seed=None):
    """Zelfde seed geeft dezelfde inhoud, zodat dubbele bestanden na te bootsen zijn."""
    full = os.path.join(root, path)
    os.makedirs(os.path.dirname(full), exist_ok=True)
    block = (seed or path).encode().ljust(64, b".") * 16384
    left = int(megabytes * 1_000_000)
    with open(full, "wb") as out:
        n = 0
        while left > 0:
            part = (n.to_bytes(8, "big") + block)[: min(left, 1_000_000)]
            out.write(part)
            left -= len(part)
            n += 1
    os.utime(full, (now - days * 86400,) * 2)
    return full


os.makedirs(nas, exist_ok=True)
os.makedirs(backup, exist_ok=True)
write(mac, "Movies/Exports/vakantie-noorwegen-definitief.mov", 184, 412, "noorwegen")
write(mac, "Movies/Exports/verjaardag-opa-1080p.mp4", 96, 530)
write(mac, "Movies/Opnames/drone-kust-ruw.mov", 142, 260)
write(mac, "Movies/Opnames/podcast-aflevering-12.wav", 58, 210)
write(mac, "Movies/Project Bruiloft.fcpbundle/Original Media/clip-01.mov", 74, 300)
write(mac, "Downloads/Xcode_16.xip", 88, 320)
write(mac, "Downloads/ubuntu-24.04.iso", 67, 240)
write(mac, "Downloads/vakantie-noorwegen-definitief.mov", 184, 40, "noorwegen")
write(mac, "Downloads/handleiding.pdf", 9, 15, "handleiding")
write(mac, "Documents/handleiding.pdf", 9, 200, "handleiding")
write(mac, "Documents/Administratie/jaarstukken-2023.zip", 31, 700)
write(mac, "Documents/scriptie-back-up.zip", 22, 900)
write(mac, "Projecten/webshop/package.json", 0.001, 200)
write(mac, "Projecten/webshop/package-lock.json", 0.001, 200)
write(mac, "Projecten/webshop/node_modules/next/dist/bundle.js", 64, 200)
write(mac, "Projecten/webshop/node_modules/typescript/lib/tsc.js", 21, 200)
write(mac, "Projecten/webshop/.next/cache/webpack.pack", 37, 200)
write(mac, "Projecten/webshop/src/app.tsx", 0.02, 200)
with open(write(mac, "Projecten/chatbot-demo/requirements.txt", 0.001, 90), "w") as out:
    out.write("torch==2.9.0\nfastapi==0.121.0\n")
write(mac, "Projecten/chatbot-demo/.venv/lib/python3.12/site-packages/torch/lib/libtorch.dylib", 118, 90)
write(mac, "Projecten/chatbot-demo/main.py", 0.01, 90)
write(mac, "Projecten/spelletje/Cargo.toml", 0.001, 150)
write(mac, "Projecten/spelletje/target/debug/spelletje", 45, 150)
write(mac, "Projecten/nieuwe-app/package.json", 0.001, 1)
write(mac, "Projecten/nieuwe-app/node_modules/react/index.js", 28, 1)
write(mac, "Projecten/nieuwe-app/src/main.tsx", 0.01, 0)
write(mac, "Music/Music Library.musiclibrary/Library.musicdb", 12, 20)
write(mac, "Library/Developer/Xcode/DerivedData/Weerapp-bwqhzx/Build/app.o", 92, 35)
write(mac, "Library/Developer/Xcode/DerivedData/Boodschappen-aqhfke/Build/app.o", 41, 140)
write(mac, "Library/Developer/Xcode/iOS DeviceSupport/iPhone16,1 18.2 (22C152)/Symbols/dyld", 63, 200)
write(mac, "Library/Developer/CoreSimulator/Devices/1A2B/data/x.bin", 54, 100)
write(mac, ".cache/huggingface/hub/models--openai--whisper-large-v3/blobs/a", 134, 120)
write(mac, ".lmstudio/models/qwen/Qwen3-8B-GGUF/model.gguf", 171, 60)
write(mac, ".ollama/models/blobs/sha256-a", 1, 60)
manifest = write(mac, ".ollama/models/manifests/registry.ollama.ai/library/llama3.2/3b", 0.001, 60)
with open(manifest, "w") as out:
    out.write('{"layers":[{"size":120000000}]}')
write(mac, ".npm/_cacache/content-v2/a", 77, 5)
write(mac, "Library/Caches/pip/http/a", 38, 60)
write(mac, "Library/Caches/Homebrew/downloads/a.tar.gz", 29, 90)
write(mac, "Library/Caches/JetBrains/IntelliJIdea2025.1/index", 44, 300)
write(mac, "Library/Application Support/Cursor/CachedData/a", 24, 3)
write(mac, "Library/Containers/com.docker.docker/Data/vms/0/data/Docker.raw", 146, 2)
write(mac, "Library/Caches/com.spotify.client/Data/a", 66, 4)
git = ["git", "-C", os.path.join(mac, "Projecten/webshop"), "-c", "user.name=test", "-c", "user.email=test@example.com"]
for step in (["init", "-q"], ["add", "package.json"], ["commit", "-qm", "begin"], ["worktree", "add", "-q", os.path.join(mac, "Projecten/webshop/.claude/worktrees/betaalpagina")]):
    subprocess.run(git + step, check=True)
write(mac, "Projecten/webshop/.claude/worktrees/betaalpagina/public/film.mp4", 18, 40)
write(mac, "Projecten/webshop/.claude/worktrees/betaalpagina/node_modules/a.js", 52, 40)
pictures = os.path.join(mac, "Pictures")
os.makedirs(pictures)
source = "/System/Library/CoreServices/DefaultDesktop.heic"
for name, width in (("bergmeer.jpg", 3000), ("bergmeer-klein.jpg", 1200), ("bergmeer-iphone.heic", 2000)):
    if os.path.exists(source):
        subprocess.run(["sips", "-s", "format", "heic" if name.endswith("heic") else "jpeg", "-Z", str(width), source, "--out", os.path.join(pictures, name)], check=False, capture_output=True)

# Twee stille projecten: een dat ook online staat en een dat alleen hier staat. Er gaat niets naar internet.
for name, days, online in (("portfolio-2025", 210, True), ("recepten-app", 150, False)):
    folder = os.path.join(mac, "Projecten", name)
    write(mac, f"Projecten/{name}/package.json", 0.001, days)
    write(mac, f"Projecten/{name}/public/video.mp4", 24 if online else 16, days)
    with open(write(mac, f"Projecten/{name}/.gitignore", 0.001, days), "w") as out:
        out.write(".env\nnode_modules\n")
    write(mac, f"Projecten/{name}/.env", 0.001, days)
    git = ["git", "-C", folder, "-c", "user.name=Test", "-c", "user.email=test@example.com"]
    subprocess.run(git + ["init", "-q", "-b", "main"], check=True)
    subprocess.run(git + ["add", "."], check=True)
    subprocess.run(git + ["commit", "-q", "-m", "begin"], check=True)
    if online:
        subprocess.run(git + ["remote", "add", "origin", "https://github.com/voorbeeld/portfolio-2025.git"], check=True)
        subprocess.run(git + ["update-ref", "refs/remotes/origin/main", "HEAD"], check=True)
    for path in ("package.json", "public/video.mp4", ".gitignore", ".env", ".git/HEAD", ".git/logs/HEAD"):
        os.utime(os.path.join(folder, path), (now - days * 86400,) * 2)

# Een echte opname met een kleinere export ervan, als ffmpeg er is.
ffmpeg = shutil.which("ffmpeg")
if ffmpeg:
    for name, size, quality in (("fractal-opname.mov", "1920:1080", "14"), ("fractal-voor-whatsapp.mp4", "640:360", "24")):
        subprocess.run([ffmpeg, "-loglevel", "error", "-f", "lavfi", "-i", "mandelbrot=size=1920x1080:rate=25", "-t", "6", "-vf", "scale=" + size,
                        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-crf", quality, os.path.join(mac, "Movies", name)], check=True)

write(nas, "Movies/Exports/vakantie-noorwegen-definitief.mov", 184, 412, "noorwegen")
write(nas, "Downloads/ubuntu-24.04.iso", 67, 240, "Downloads/ubuntu-24.04.iso")
write(nas, "Movies/Exports/trouwfilm-2019.mov", 40, 1500)
write(backup, "Movies/Exports/vakantie-noorwegen-definitief.mov", 184, 412, "noorwegen")
write(backup, "Downloads/ubuntu-24.04.iso", 67, 240, "Downloads/ubuntu-24.04.iso")
print(f"Klaar: {mac}")
