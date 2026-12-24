#!/usr/bin/env bash
# Puts Discord's Social SDK where the release build looks for it
# (app/libs-private/, gitignored). The file is Discord's, so it is kept in the
# owner's private repository and never in this public one. It needs access to
# that repository: a cloud session attaches tryptz/tryptify-servers first.
set -euo pipefail

repo=https://github.com/tryptz/tryptify-servers
branch=tryptz/build-files
name=discord_partner_sdk.aar
sha=4001d396ee59ee5883440811c965993e63b0c4b7c0010f0d164b84e8508ed978

to="$(cd "$(dirname "$0")/.." && pwd)/app/libs-private"
matches() { [ -f "$1" ] && echo "$sha  $1" | sha256sum --check --status; }

if matches "$to/$name"; then
    echo "Discord SDK already in place"
    exit 0
fi

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
git clone --quiet --depth 1 --single-branch --branch "$branch" "$repo" "$tmp/files"
matches "$tmp/files/$name" || { echo "$name is not the file expected (SHA-256 differs)" >&2; exit 1; }
mkdir -p "$to"
install -m 644 "$tmp/files/$name" "$to/$name"
echo "Discord SDK ready in app/libs-private/"
