# Security

Spacio has access to all your files, so we take these reports seriously:

- Spacio removes, moves or changes something it should not, or cannot put it back.
- A file, folder name or link can trick Spacio into touching something outside the folder you chose.
- Spacio runs a program or command it should not.
- Information about your files leaves your Mac.

## Reporting

Please do not open a public issue. Use **Report a vulnerability** on the Security tab of this repository. Describe the steps
with made-up files, and leave out private paths and names.

Fixes are made for the latest version only.

## What Spacio does and does not do

- It makes no internet connections. It only talks to Ollama on `127.0.0.1` if that is running.
- It never asks for your password and never stores one. macOS keeps the password of your NAS.
- Its own data stays in `~/Library/Application Support/com.incedo.spacio` on your Mac.
