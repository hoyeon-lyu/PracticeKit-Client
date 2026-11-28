// PracticeKit Client defaults — made by Claude (Anthropic) for hoyeon-lyu.
#pragma once

#include <QString>

class MinecraftInstance;
class QWidget;

namespace PracticeKitDefaults {
// Folder with the bundled resource packs and modpack (inside the app bundle).
QString bundleDir();
// Path of the bundled 26.2 modpack, or empty if missing.
QString bundledModpack();
// Copy the bundled resource packs into the instance and, if the instance has no options.txt yet,
// enable them in the right order for that Minecraft version.
void applyToInstance(MinecraftInstance* instance);
// Default JVM arguments: G1 tuning that every Java version from 8 to 25 accepts.
QString defaultJvmArgs();
}  // namespace PracticeKitDefaults
