#!/bin/bash
# Builds the Minecraft 26.3 jar from the same source: copies src/ into build263/, swaps in versions/26.3/Compat.java
# and the 26.3 dependency versions, then runs gradle there. Output: build263/build/libs/practicekit-<version>+26.3.jar
# Needs JDK 25 (JAVA_HOME). The 26.2 jar is the normal ./gradlew build.
set -e
R=$(cd "$(dirname "$0")" && pwd); B=$R/build263
mkdir -p "$B"
rm -rf "$B/src" && cp -r "$R/src" "$B/src"
cp "$R/versions/26.3/Compat.java" "$B/src/main/java/kr/hoyeon/practicekit/compat/Compat.java"
cp -r "$R/build.gradle" "$R/settings.gradle" "$R/gradle" "$R/gradlew" "$R/LICENSE" "$B/"
V=$(grep '^version=' "$R/gradle.properties" | cut -d= -f2)
sed -e 's/^minecraft_version=.*/minecraft_version=26.3/' -e 's/^fabric_api_version=.*/fabric_api_version=0.167.0+26.3/' -e 's/^fantasy_version=.*/fantasy_version=0.8.4+26.3/' \
    -e "s/^version=.*/version=$V+26.3/" "$R/gradle.properties" > "$B/gradle.properties"
sed -i.bak 's/"minecraft": "~26.2"/"minecraft": "~26.3"/' "$B/src/main/resources/fabric.mod.json" && rm -f "$B/src/main/resources/fabric.mod.json.bak"
cd "$B" && ./gradlew build --no-daemon -q
ls "$B/build/libs"
