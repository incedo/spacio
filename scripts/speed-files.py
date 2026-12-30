#!/usr/bin/env python3
"""Maakt testbestanden voor de snelheidsmeting (ongeveer 16 GB)."""
import os, random, sys

base = sys.argv[1]
random.seed(7)
noise = os.urandom(64 << 20)

def write(path, size, seed):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    pick = random.Random(seed)
    with open(path, "wb") as f:
        while size > 0:
            n = min(size, 4 << 20)
            start = pick.randrange(len(noise) - n)
            f.write(noise[start:start + n])
            size -= n

def family(kind, groups, low, high):
    """Per grootte twee gelijke bestanden, en bij een op de drie nog een ander bestand dat alleen even groot is."""
    for i in range(groups):
        size = random.randrange(low, high)
        write(f"{base}/dubbel/{kind}/a{i % 50}/{i}.bin", size, f"{kind}{i}")
        write(f"{base}/dubbel/{kind}/b{i % 50}/{i} kopie.bin", size, f"{kind}{i}")
        if i % 3 == 0: write(f"{base}/dubbel/{kind}/c{i % 50}/{i} anders.bin", size, f"{kind}{i}x")

family("klein", 8000, 40_000, 400_000)
family("middel", 500, 1_000_000, 12_000_000)
family("groot", 6, 200_000_000, 500_000_000)
for p in range(60):
    for m in range(500):
        for n in range(10):
            write(f"{base}/dubbel/projecten/p{p}/node_modules/m{m}/f{n}.js", 60, f"{p}{m}{n}")
