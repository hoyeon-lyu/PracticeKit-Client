// PracticeKit Client defaults — made by Claude (Anthropic) for hoyeon-lyu.
#pragma once

#include <QString>

#include "tasks/Task.h"

class MinecraftInstance;
class QWidget;

namespace PracticeKitDefaults {
// Folder with the bundled resource packs and modpack (inside the app bundle).
QString bundleDir();
// Path of the bundled modpack for a Minecraft version ("26.2", "26.3"), or empty if missing.
QString bundledModpack(const QString& mcVersion = QStringLiteral("26.2"));
// Path of the bundled PracticeKit jar built for a Minecraft version, or empty if there is none.
QString bundledModJar(const QString& mcVersion, const QString& prefix = QStringLiteral("practicekit"));
// Copy the bundled resource packs into the instance and, if the instance has no options.txt yet,
// enable them in the right order for that Minecraft version.
void applyToInstance(MinecraftInstance* instance);
// Fills the mods folder of a NEW Fabric instance: the bundled PracticeKit, Screen Recorder, Plugin Singleplayer and
// Live2D HUD jars built for its Minecraft version, plus the third-party mods listed in default-mods.json (the 26.3
// instance's mods), each in its newest Modrinth build for that version (mods without one are skipped). Never fails
// the instance: problems are logged and the instance is created with what could be installed.
Task::Ptr defaultModsTask(const QString& mcVersion, const QString& modsDir);
// True when the bundle has PracticeKit built for this Minecraft version (new instances of it get Fabric and the mods).
bool supportsVersion(const QString& mcVersion);
// Default JVM arguments: G1 tuning that every Java version from 8 to 25 accepts.
QString defaultJvmArgs();
/** The JVM flags older versions used as default (to replace them when still unchanged). */
QString oldJvmArgs();
}  // namespace PracticeKitDefaults
