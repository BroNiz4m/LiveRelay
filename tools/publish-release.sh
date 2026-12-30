#!/usr/bin/env bash
# Publishes the packages that were built last: bash tools/publish-release.sh <folder with update-key.pem> <notes.txt> [normal|critical]
# The apps show the notes up to a line with only ---; what follows is for the download page.
# Everybody with the app is offered this version. It goes to GitHub as a branch upload/v1.2.3, which .github/workflows/publish.yml turns into a release.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"; keys="${1:?Give the folder of the keys}"; notes="$(realpath "${2:?Give the notes}")"; severity="${3:-normal}"
version="$(sed -n 's/^liverelay.version=//p' gradle.properties | tr -d '\r')"; remote="$(git remote get-url origin)"; address="${remote%.git}"; out="build/release/$version"
apk=app-android/build/outputs/apk/release/app-android-release.apk; main=app-desktop/build/compose/binaries/main
rm -rf "$out"; mkdir -p "$out/.github/workflows"
node tools/make-release.mjs --version "$version" --base "$address/releases/download/v$version" --key "$keys/update-key.pem" --out "$out/files" --apk "$apk" --msi "$main/msi/LiveRelay-$version.msi" --severity "$severity" --notes "$(sed '/^---$/,$d' "$notes")"
cp "$main/exe/LiveRelay-$version.exe" "$out/files/"; cp "$notes" "$out/notes.txt"; cp .github/workflows/publish.yml "$out/.github/workflows/"
name="$(git config user.name)"; mail="$(git config user.email)"
cd "$out"; git init -q -b upload; git config core.autocrlf false; git add -A; git -c user.name="$name" -c user.email="$mail" commit -q -m "Files of LiveRelay $version"
git push "$remote" "HEAD:refs/heads/upload/v$version"; rm -rf .git
