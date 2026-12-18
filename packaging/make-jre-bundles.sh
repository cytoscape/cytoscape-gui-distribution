#!/bin/bash

# Creates the Java runtime bundles for the Windows and macOS installers from
# unmodified Eclipse Temurin JREs. Runs on Linux and macOS.
#
# install4j's own "createbundle" tool only makes bundles for the platform it
# runs on, so this follows the "JRE bundle format" section of its manual.
#
# Usage: ./make-jre-bundles.sh RELEASE [OUTPUT_DIR]
#   e.g. ./make-jre-bundles.sh jdk-25.0.5.1+2
#
# Needs curl, python3, tar and unzip. Set TEMURIN_DIR to a folder that already
# has the Adoptium archives to avoid downloading them again.

set -euo pipefail

if [ $# -lt 1 ]; then
	sed -n '3,14s/^# \{0,1\}//p' "$0"
	exit 1
fi

RELEASE=$1
OUT=${2:-target/jres}
VERSION=${RELEASE#jdk-}
VERSION=${VERSION%%+*}

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$OUT"
OUT=$(cd "$OUT" && pwd)

sha256() { if command -v sha256sum >/dev/null; then sha256sum "$1"; else shasum -a 256 "$1"; fi | cut -d' ' -f1; }

# bundle ADOPTIUM_OS ADOPTIUM_ARCH INSTALL4J_PLATFORM
bundle() {
	local api="https://api.adoptium.net/v3/assets/release_name/eclipse/${RELEASE/+/%2B}"
	local sum url name archive root
	read -r sum url name < <(curl -sSfL "$api?os=$1&architecture=$2&image_type=jdk&heap_size=normal&jvm_impl=hotspot&project=jdk" |
		python3 -c 'import json,sys; p=json.load(sys.stdin)["binaries"][0]["package"]; print(p["checksum"],p["link"],p["name"])')

	archive="${TEMURIN_DIR:-$WORK}/$name"
	[ -f "$archive" ] || curl -sSfL -o "$archive" "$url"
	if [ "$(sha256 "$archive")" != "$sum" ]; then
		echo "Checksum mismatch: $archive" >&2
		exit 1
	fi

	mkdir "$WORK/$3"
	case $name in
		*.zip) unzip -q "$archive" -d "$WORK/$3" ;;
		*) tar xzf "$archive" -C "$WORK/$3" ;;
	esac

	# The archive has a single top folder; its contents become the bundle root:
	# bin, lib, ... on Windows and Contents on macOS.
	root=$(echo "$WORK/$3"/*)

	# If found remove src.zip which is the source code for the bundle
	# Removing this file saves ~50mb 
    if [ "$1" = "mac" ]; then
        rm -f "$root/Contents/Home/lib/src.zip"
    else
        rm -f "$root/lib/src.zip"
    fi

	(cd "$root" && chmod -R u+rwX,go+rX . && COPYFILE_DISABLE=1 tar czf "$OUT/$3-$VERSION.tar.gz" *)
	echo "$OUT/$3-$VERSION.tar.gz"
}

bundle windows x64 windows-amd64
bundle mac x64 macos-amd64
bundle mac aarch64 macos-aarch64
