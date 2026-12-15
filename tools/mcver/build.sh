#!/bin/bash
# Builds one of the PracticeKit mods for one Minecraft version from the shared source.
#
#   tools/mcver/build.sh <mod dir> <minecraft version>     e.g. tools/mcver/build.sh practicekit-mod 1.21.11
#   tools/mcver/build.sh <mod dir> all                      every version in versions.tsv
#
# Stages <mod dir>/build-mc/<version>/ (git-ignored): copies src/, runs preprocess.py for that version
# (//#if MC >= ... blocks), sets the version's Minecraft / Fabric API / Fantasy versions, the Java release, the
# fabric.mod.json "minecraft" and "java" entries and the mixin compatibility level, switches the Gradle plugin for
# obfuscated versions (<= 1.21.11: fabric-loom-remap + official Mojang mappings), then runs Gradle there.
# Output: <mod dir>/build-mc/<version>/build/libs/<mod>-<mod version>+<minecraft version>.jar
# Needs JDK 25 (JAVA_HOME); the 1.21.x jars are compiled for Java 21.
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
MOD=$(cd "$1" && pwd)
WANT=$2
TABLE=$HERE/versions.tsv

build_one() {
	local MC=$1 FAMILY=$2 JAVA=$3 FAPI=$4 FANTASY=$5
	local B=$MOD/build-mc/$MC
	echo "== $(basename "$MOD") for Minecraft $MC ($FAMILY, Java $JAVA)"
	mkdir -p "$B"
	rm -rf "$B/src"
	cp -r "$MOD/src" "$B/src"
	cp -r "$MOD/build.gradle" "$MOD/settings.gradle" "$MOD/gradle" "$MOD/gradlew" "$B/"
	[ -f "$MOD/LICENSE" ] && cp "$MOD/LICENSE" "$B/"
	python3 "$HERE/preprocess.py" --swaps "$MOD/mcver-swaps.tsv" "$MC" "$B/src"

	local V
	V=$(grep '^version=' "$MOD/gradle.properties" | cut -d= -f2)
	sed -e "s/^minecraft_version=.*/minecraft_version=$MC/" \
		-e "s/^fabric_api_version=.*/fabric_api_version=$FAPI/" \
		-e "s/^fantasy_version=.*/fantasy_version=$FANTASY/" \
		-e "s/^version=.*/version=$V+$MC/" "$MOD/gradle.properties" > "$B/gradle.properties"

	local FMJ=$B/src/main/resources/fabric.mod.json
	sed -i -E "s/\"minecraft\": *\"[^\"]*\"/\"minecraft\": \"$MC\"/; s/\"java\": *\"[^\"]*\"/\"java\": \">=$JAVA\"/" "$FMJ"
	find "$B/src" -name '*.mixins.json' -exec sed -i -E "s/\"compatibilityLevel\": *\"JAVA_[0-9]+\"/\"compatibilityLevel\": \"JAVA_$JAVA\"/" {} +

	sed -i -E "s/release = [0-9]+/release = $JAVA/; s/JavaVersion.VERSION_[0-9]+/JavaVersion.VERSION_$JAVA/g" "$B/build.gradle"
	if [ "$FAMILY" = legacy ]; then
		sed -i -E \
			-e "s/id 'net.fabricmc.fabric-loom' /id 'net.fabricmc.fabric-loom-remap' /" \
			-e 's/^(\s*)minecraft (".*")$/\1minecraft \2\n\1mappings loom.officialMojangMappings()/' \
			-e 's/^(\s*)implementation (".*")$/\1modImplementation \2/' "$B/build.gradle"
		# legacy (obfuscated) Minecraft needs a mixin refmap for the intermediary names; Loom 1.19 only writes it with this
		printf '\nloom { mixin { useLegacyMixinAp = true } }\n' >> "$B/build.gradle"
	fi

	printf '\ntasks.withType(JavaCompile).configureEach { options.compilerArgs += ["-Xmaxerrs", "5000"] }\n' >> "$B/build.gradle"
	(cd "$B" && timeout 2400 ./gradlew build --no-daemon -q --max-workers=1)
	ls "$B/build/libs" | grep -v sources
	if [ "$FAMILY" = legacy ]; then
		# every mixin config in the shipped jar must name a refmap that is in the jar (else the game stops at start)
		local JAR LIST RM
		JAR=$(ls "$B"/build/libs/*.jar | grep -v -- -sources | head -1)
		LIST=$(unzip -Z1 "$JAR")
		for cfg in $(grep 'mixins\.json$' <<< "$LIST"); do
			RM=$(unzip -p "$JAR" "$cfg" | python3 -c 'import json,sys; print(json.load(sys.stdin).get("refmap",""))')
			if [ -z "$RM" ] || ! grep -qx "$RM" <<< "$LIST"; then echo "$cfg in $JAR has no refmap"; exit 1; fi
		done
		echo "refmaps ok"
	fi
	# mixin targets are only checked when the game starts; look them up in this version's jar now
	python3 "$HERE/check_mixins.py" "$MOD" "$MC"
}

found=0
while IFS=$'\t' read -r MC FAMILY JAVA FAPI FANTASY; do
	[[ -z "$MC" || "$MC" == \#* ]] && continue
	if [ "$WANT" = all ] || [ "$WANT" = "$MC" ]; then
		found=1
		build_one "$MC" "$FAMILY" "$JAVA" "$FAPI" "$FANTASY"
	fi
done < "$TABLE"
[ "$found" = 1 ] || { echo "Unknown version $WANT (see $TABLE)"; exit 1; }
