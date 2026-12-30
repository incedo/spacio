#!/usr/bin/env python3
"""Toont kort waarom tests mislukten."""
import glob, re
for path in glob.glob("*/build/test-results/*/*.xml"):
    text = open(path).read()
    for name, body in re.findall(r'<testcase name="([^"]+)"[^>]*>\s*<failure[^>]*>(.*?)</failure>', text, re.S):
        lines = body.split("\n")
        print(name, *lines[:6], *[l for l in lines[6:] if "com.incedo" in l][:6], sep="\n  ")
