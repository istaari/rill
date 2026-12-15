#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
[[ $(uname -sm) == "Linux x86_64" ]] || { echo "Use Linux x86_64 or run connectedDebugAndroidTest instead."; exit 1; }
version=2.1.0-39
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
for module in libtorrent4j libtorrent4j-linux; do
    curl -fsSL --retry 3 -o "$work/$module.jar" "https://repo.maven.apache.org/maven2/org/libtorrent4j/$module/$version/$module-$version.jar"
done
(
    cd "$work"
    sha256sum -c <<'SUMS'
f3cc58c318c7bcb680c9e20fd69695dd149602f33ccd953f932790dc771a4e35  libtorrent4j.jar
4b68d9fcc4e7a7599daec660e87382ea4edb958e19ddda791ca8e7d6c119e835  libtorrent4j-linux.jar
SUMS
    unzip -q libtorrent4j-linux.jar lib/x86_64/libtorrent4j.so
)
javac -cp "$work/libtorrent4j.jar" -d "$work/classes" app/src/main/java/dev/rill/client/{Engine,NativeSession,Store,Transfer}.java integration/Loopback.java
java -Djava.library.path="$work/lib/x86_64" -cp "$work/classes:$work/libtorrent4j.jar" dev.rill.client.Loopback
