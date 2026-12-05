// PracticeKit Client defaults — made by Claude (Anthropic) for hoyeon-lyu.
#pragma once

#include <QString>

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
// Default JVM arguments: G1 tuning that every Java version from 8 to 25 accepts.
QString defaultJvmArgs();
/** The JVM flags older versions used as default (to replace them when still unchanged). */
QString oldJvmArgs();
}  // namespace PracticeKitDefaults
