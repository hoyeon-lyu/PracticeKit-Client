#!/bin/bash
# The 26.3 jar from the same source: build263/ gets src/ and the 26.3 versions. Output: build263/build/libs/screenrecorder-<v>+26.3.jar
set -e
R=/home/claude/recmod; B=$R/build263
mkdir -p $B
rm -rf $B/src && cp -r $R/src $B/src
cp $R/versions/26.3/FrameGrabber.java $B/src/client/java/kr/hoyeon/screenrecorder/FrameGrabber.java
cp $R/versions/26.3/MinecraftMixin.java $B/src/client/java/kr/hoyeon/screenrecorder/mixin/MinecraftMixin.java
cp $R/versions/26.3/PreviewTexture.java $B/src/client/java/kr/hoyeon/screenrecorder/PreviewTexture.java
cp -r $R/build.gradle $R/settings.gradle $R/gradle $R/gradlew $B/
V=$(grep '^version=' $R/gradle.properties | cut -d= -f2)
sed -e 's/^minecraft_version=.*/minecraft_version=26.3/' -e 's/^fabric_api_version=.*/fabric_api_version=0.167.0+26.3/' \
    -e "s/^version=.*/version=$V+26.3/" $R/gradle.properties > $B/gradle.properties
sed -i 's/"minecraft": "~26.2"/"minecraft": "~26.3"/' $B/src/main/resources/fabric.mod.json
cd $B && export JAVA_HOME=/home/claude/jdk/jdk-25.0.5.1+2 && timeout 1500 ./gradlew build --no-daemon -q --max-workers=1
ls $B/build/libs
