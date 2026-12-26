#!/usr/bin/env bash
# Creates the signing key, the public GitHub repo "HexCast", stores the key in
# GitHub secrets, and pushes. Run once, from Termux.
set -u
cd "$(dirname "$0")/.." || exit 1

command -v gh >/dev/null || { echo "Install gh: pkg install gh"; exit 1; }
command -v keytool >/dev/null || { echo "Install Java: pkg install openjdk-17"; exit 1; }
gh auth status >/dev/null 2>&1 || gh auth login
gh auth setup-git >/dev/null 2>&1

LOGIN=$(gh api user -q .login) || { echo "Could not read your GitHub login."; exit 1; }
echo "GitHub account: $LOGIN"
UP=app/src/main/java/com/hexrush/hexcast/Updater.kt
sed -i "s#aarush-soni/HexCast#$LOGIN/HexCast#g" "$UP" docs/index.html README.md
echo "Repo address: $LOGIN/HexCast"

# ----- signing key (made once, kept outside the project) -----
KDIR="$HOME/hexcast-keys"
KS="$KDIR/hexcast-release.jks"
PWF="$KDIR/password.txt"
mkdir -p "$KDIR"; chmod 700 "$KDIR"
if [ ! -f "$KS" ]; then
  head -c 48 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 28 > "$PWF"
  chmod 600 "$PWF"
  echo "Creating the signing key (this can take a minute)..."
  keytool -genkeypair -keystore "$KS" -storetype PKCS12 -alias hexcast \
    -keyalg RSA -keysize 4096 -validity 36500 \
    -storepass "$(cat "$PWF")" -keypass "$(cat "$PWF")" \
    -dname "CN=HexCast, O=Hexeck, C=IN" || exit 1
  chmod 600 "$KS"
fi
echo
echo "=== Fingerprints of your signing key (needed for Google sign-in) ==="
keytool -list -v -keystore "$KS" -storepass "$(cat "$PWF")" 2>/dev/null | grep -E 'SHA1|SHA256'
echo "==================================================================="
echo "BACK UP the folder $KDIR somewhere private (NOT on GitHub)."
echo "If you lose it you can never publish an update that installs over the old app."
echo

# ----- repo -----
if [ ! -d .git ]; then
  git init -q -b main
fi
git config user.name  >/dev/null || git config user.name  "$LOGIN"
git config user.email >/dev/null || git config user.email "$LOGIN@users.noreply.github.com"
git add -A
git commit -q -m "HexCast 0.4.0: first public release" || true

if ! gh repo view "$LOGIN/HexCast" >/dev/null 2>&1; then
  gh repo create HexCast --public --source=. --remote=origin \
    --description "Live stream your Android screen to YouTube, Twitch and Kick" || exit 1
fi
git remote get-url origin >/dev/null 2>&1 || git remote add origin "https://github.com/$LOGIN/HexCast.git"

# ----- secrets (before the first push so the first build can sign) -----
base64 -w0 "$KS" | gh secret set KEYSTORE_B64 --repo "$LOGIN/HexCast" || exit 1
gh secret set KEYSTORE_PASSWORD --repo "$LOGIN/HexCast" < "$PWF" || exit 1

git push -u origin main || exit 1

# ----- website for the privacy policy (GitHub Pages, /docs) -----
gh api -X POST "repos/$LOGIN/HexCast/pages" -f "source[branch]=main" -f "source[path]=/docs" >/dev/null 2>&1 || true

echo
echo "Pushed. Build started:"
sleep 8
gh run watch --repo "$LOGIN/HexCast" --exit-status || gh run list --repo "$LOGIN/HexCast" -L 3
echo
echo "Release page:  https://github.com/$LOGIN/HexCast/releases"
echo "Privacy page:  https://$LOGIN.github.io/HexCast/privacy.html (live in a few minutes)"
