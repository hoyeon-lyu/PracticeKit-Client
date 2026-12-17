// PracticeKit Client defaults — made by Claude (Anthropic) for hoyeon-lyu.
#include "PracticeKitDefaults.h"

#include <QVersionNumber>

#include <QCoreApplication>
#include <QCryptographicHash>
#include <QDateTime>
#include <QDebug>
#include <QDir>
#include <QDirIterator>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QStringList>
#include <QTimeZone>

#include "Application.h"
#include "BuildConfig.h"
#include "FileSystem.h"
#include "net/ApiRequest.h"
#include "net/NetJob.h"
#include "minecraft/Component.h"
#include "minecraft/MinecraftInstance.h"
#include "minecraft/PackProfile.h"

namespace PracticeKitDefaults {

QString bundleDir()
{
    const QString appDir = QCoreApplication::applicationDirPath();
    const QStringList candidates = {
        FS::PathCombine(appDir, "..", "Resources", "practicekit"),  // macOS .app bundle
        FS::PathCombine(appDir, "practicekit"),                     // Windows / portable
        FS::PathCombine(appDir, "..", "share", "practicekit"),      // Linux install prefix
    };
    for (const auto& c : candidates) {
        if (QDir(c).exists())
            return QDir(c).absolutePath();
    }
    return {};
}

QString bundledModpack(const QString& mcVersion)
{
    const QString dir = bundleDir();
    if (dir.isEmpty())
        return {};
    const QString path = FS::PathCombine(dir, QString("PracticeKit-%1.mrpack").arg(mcVersion));
    return QFileInfo::exists(path) ? path : QString();
}

QString bundledModJar(const QString& mcVersion, const QString& prefix)
{
    const QString dir = bundleDir();
    if (dir.isEmpty())
        return {};
    // 26.2 builds are named <prefix>-<v>.jar, other Minecraft versions <prefix>-<v>+<mc>.jar.
    QDir bundledMods(FS::PathCombine(dir, "mods"));
    QStringList matches;
    for (const auto& name : bundledMods.entryList({ prefix + "-*.jar" }, QDir::Files)) {
        const bool tagged = name.contains('+');
        if ((mcVersion == "26.2" && !tagged) || (tagged && name.endsWith("+" + mcVersion + ".jar")))
            matches << name;
    }
    return matches.size() == 1 ? bundledMods.filePath(matches.first()) : QString();
}

bool supportsVersion(const QString& mcVersion)
{
    return !bundledModJar(mcVersion, "practicekit").isEmpty();
}

namespace {
class DefaultModsTask : public Task {
   public:
    DefaultModsTask(QString mcVersion, QString modsDir) : m_mc(std::move(mcVersion)), m_mods(std::move(modsDir)) {}

   protected:
    void executeTask() override
    {
        setStatus(QObject::tr("Installing the default mods"));
        FS::ensureFolderPathExists(m_mods);
        for (const QString& prefix : { QStringLiteral("practicekit"), QStringLiteral("screenrecorder"), QStringLiteral("pluginsp"),
                                       QStringLiteral("live2dhud") }) {
            const QString src = bundledModJar(m_mc, prefix);
            if (!src.isEmpty() && !QFile::copy(src, FS::PathCombine(m_mods, QFileInfo(src).fileName())))
                qWarning() << "PracticeKit: could not copy" << src;
        }

        QStringList hashes;
        QFile list(FS::PathCombine(bundleDir(), "default-mods.json"));
        if (list.open(QIODevice::ReadOnly)) {
            for (const auto& m : QJsonDocument::fromJson(list.readAll()).object().value("mods").toArray())
                hashes << m.toObject().value("sha1").toString();
        }
        if (hashes.isEmpty()) {
            emitSucceeded();
            return;
        }
        // Modrinth's "latest version of each of these files" for this Minecraft version and Fabric
        QJsonObject body;
        body["hashes"] = QJsonArray::fromStringList(hashes);
        body["algorithm"] = "sha1";
        body["loaders"] = QJsonArray{ "fabric" };
        body["game_versions"] = QJsonArray{ m_mc };
        m_job = makeShared<NetJob>("PracticeKit default mods", APPLICATION->network());
        auto [request, response] = Net::ApiRequest::makeByteArray(QUrl(BuildConfig.MODRINTH_PROD_URL + "/version_files/update"),
                                                                  QJsonDocument(body).toJson(QJsonDocument::Compact));
        m_job->addNetAction(request);
        connect(m_job.get(), &Task::finished, this, [this, response] {
            if (!m_job->wasSuccessful()) {
                qWarning() << "PracticeKit: Modrinth lookup failed:" << m_job->failReason();
                emitSucceeded();
                return;
            }
            download(QJsonDocument::fromJson(*response).object());
        });
        m_job->start();
    }

   private:
    void download(const QJsonObject& versions)
    {
        m_files = makeShared<NetJob>("PracticeKit default mod files", APPLICATION->network());
        QStringList names;
        for (const auto& v : versions) {
            const QJsonArray files = v.toObject().value("files").toArray();
            QJsonObject file = files.isEmpty() ? QJsonObject() : files.first().toObject();
            for (const auto& f : files)
                if (f.toObject().value("primary").toBool())
                    file = f.toObject();
            const QString name = QFileInfo(file.value("filename").toString()).fileName();  // no paths from the network
            const QString url = file.value("url").toString();
            if (name.isEmpty() || !name.endsWith(".jar") || url.isEmpty() || names.contains(name))
                continue;
            names << name;
            m_files->addNetAction(Net::ApiRequest::makeFile(QUrl(url), FS::PathCombine(m_mods, name)));
        }
        qInfo() << "PracticeKit: default mods for" << m_mc << names;
        if (names.isEmpty()) {
            emitSucceeded();
            return;
        }
        setStatus(QObject::tr("Downloading %1 default mods").arg(names.size()));
        propagateFromOther(m_files.get());
        connect(m_files.get(), &Task::finished, this, [this] {
            if (!m_files->wasSuccessful())
                qWarning() << "PracticeKit: some default mods could not be downloaded:" << m_files->failReason();
            emitSucceeded();
        });
        m_files->start();
    }

    QString m_mc, m_mods;
    shared_qobject_ptr<NetJob> m_job, m_files;
};
}  // namespace

Task::Ptr defaultModsTask(const QString& mcVersion, const QString& modsDir)
{
    return makeShared<DefaultModsTask>(mcVersion, modsDir);
}

QString defaultJvmArgs()
{
    // Tuned for a game client, not a server. The old server flags let the heap grow to -Xmx and never give anything
    // back (explicit GC off, no periodic GC, every expansion pre-touched), so the game soon sat at ~4.8 GB. Now G1
    // runs a light collection every 30 s when idle and returns unused heap to the system, keeping at most 30 % free
    // (Java 12+; older Java skips the flags it doesn't know thanks to IgnoreUnrecognizedVMOptions).
    return QStringLiteral(
        "-XX:+IgnoreUnrecognizedVMOptions -XX:+UseG1GC -XX:+ParallelRefProcEnabled -XX:MaxGCPauseMillis=100 "
        "-XX:+UnlockExperimentalVMOptions "
        "-XX:+DisableExplicitGC -XX:G1NewSizePercent=20 -XX:G1MaxNewSizePercent=40 -XX:G1HeapRegionSize=8M "
        "-XX:G1ReservePercent=15 -XX:InitiatingHeapOccupancyPercent=35 -XX:G1PeriodicGCInterval=30000 "
        "-XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=30 -XX:+UseStringDeduplication -XX:+PerfDisableSharedMem");
}

QString oldJvmArgs()
{
    return QStringLiteral(
        "-XX:+UseG1GC -XX:+ParallelRefProcEnabled -XX:MaxGCPauseMillis=200 -XX:+UnlockExperimentalVMOptions "
        "-XX:+DisableExplicitGC -XX:+AlwaysPreTouch -XX:G1NewSizePercent=30 -XX:G1MaxNewSizePercent=40 "
        "-XX:G1HeapRegionSize=8M -XX:G1ReservePercent=20 -XX:G1HeapWastePercent=5 -XX:G1MixedGCCountTarget=4 "
        "-XX:InitiatingHeapOccupancyPercent=15 -XX:G1MixedGCLiveThresholdPercent=90 -XX:SurvivorRatio=32 "
        "-XX:+PerfDisableSharedMem -XX:MaxTenuringThreshold=1");
}

void applyToInstance(MinecraftInstance* instance)
{
    const QString dir = bundleDir();
    if (!instance || dir.isEmpty())
        return;

    auto profile = instance->getPackProfile();
    auto mc = profile ? profile->getComponent("net.minecraft") : nullptr;
    QDateTime released = mc ? mc->getReleaseDateTime() : QDateTime();
    // Keep the built-in mods current: an instance that already has PracticeKit gets the bundled jars built for its
    // Minecraft version when they are NEWER than what it has (only practicekit-*, screenrecorder-*, pluginsp-* and
    // live2dhud-*.jar are touched). A newer jar the player put in themselves is left alone - never replaced by an
    // older bundled one. Screen Recorder, Plugin Singleplayer and Live2D HUD are added to PracticeKit instances that
    // don't have them yet, and Live2D HUD's characters are copied into <game folder>/live2d/ (missing ones only).
    if (mc) {
        QDir modsDir(instance->modsRoot());
        const auto installedOf = [&](const QString& prefix) {
            return modsDir.exists() ? modsDir.entryList({ prefix + "-*.jar" }, QDir::Files) : QStringList();
        };
        // "practicekit-2.5.0+26.3.jar" -> 2.5.0
        const auto versionOf = [](const QString& prefix, const QString& file) {
            QString v = file.mid(prefix.size() + 1);
            v.chop(4);  // ".jar"
            const int plus = v.indexOf('+');
            if (plus >= 0)
                v.truncate(plus);
            return QVersionNumber::fromString(v);
        };
        const bool hasPracticeKit = !installedOf("practicekit").isEmpty();
        for (const QString& prefix : { QStringLiteral("practicekit"), QStringLiteral("screenrecorder"), QStringLiteral("pluginsp"),
                                       QStringLiteral("live2dhud") }) {
            const QString src = bundledModJar(mc->getVersion(), prefix);
            const QStringList installed = installedOf(prefix);
            const QString name = QFileInfo(src).fileName();
            const bool add = installed.isEmpty() && prefix != "practicekit" && hasPracticeKit;
            if (src.isEmpty() || installed.contains(name) || (installed.isEmpty() && !add))
                continue;
            const QVersionNumber bundled = versionOf(prefix, name);
            QVersionNumber newest;
            for (const auto& f : installed)
                newest = qMax(newest, versionOf(prefix, f));
            if (!installed.isEmpty() && QVersionNumber::compare(newest, bundled) > 0) {
                qInfo() << "PracticeKit: keeping" << installed << "(newer than the bundled" << name << ")";
                continue;
            }
            if (QFile::copy(src, modsDir.filePath(name))) {
                for (const auto& old : installed)
                    QFile::remove(modsDir.filePath(old));
                qInfo() << "PracticeKit: installed built-in mod" << name;
            }
        }
        // characters for Live2D HUD: each bundled character folder that the instance doesn't have yet
        const QString characters = FS::PathCombine(dir, "live2d");
        if (hasPracticeKit && !installedOf("live2dhud").isEmpty() && QDir(characters).exists()) {
            const QString target = FS::PathCombine(instance->gameRoot(), "live2d");
            // copies files the instance doesn't have (new characters, new poses, parts@2x...). A file it already has is
            // replaced only when it is still exactly the copy the launcher put there before (its hash is in
            // .practicekit-bundled.json) and the bundled one has changed since - files the player edited are left alone.
            const QDir from(characters);
            const QString recordPath = FS::PathCombine(target, ".practicekit-bundled.json");
            QJsonObject record;
            {
                QFile f(recordPath);
                if (f.open(QIODevice::ReadOnly))
                    record = QJsonDocument::fromJson(f.readAll()).object();
            }
            // every version of each file that earlier PracticeKit builds shipped (instances set up before the record
            // existed still get the fixed files)
            QJsonObject history;
            {
                QFile f(FS::PathCombine(dir, "live2d-history.json"));
                if (f.open(QIODevice::ReadOnly))
                    history = QJsonDocument::fromJson(f.readAll()).object();
            }
            auto md5Of = [](const QString& path) -> QString {
                QFile f(path);
                if (!f.open(QIODevice::ReadOnly))
                    return {};
                QCryptographicHash h(QCryptographicHash::Md5);
                h.addData(&f);
                return QString::fromLatin1(h.result().toHex());
            };
            int added = 0, updated = 0;
            bool recordChanged = false;
            QDirIterator it(characters, QDir::Files, QDirIterator::Subdirectories);
            while (it.hasNext()) {
                const QString src = it.next();
                const QString rel = from.relativeFilePath(src);
                const QString dst = FS::PathCombine(target, rel);
                const QString srcHash = md5Of(src);
                if (QFileInfo::exists(dst)) {
                    const QString dstHash = md5Of(dst);
                    if (dstHash == srcHash) {
                        if (record.value(rel).toString() != srcHash) {
                            record.insert(rel, srcHash);
                            recordChanged = true;
                        }
                        continue;
                    }
                    const bool ours = record.value(rel).toString() == dstHash ||
                                      history.value(rel).toArray().contains(QJsonValue(dstHash));
                    if (!ours)
                        continue;  // not (or no longer) our copy: the player's file
                    QFile::remove(dst);
                    if (QFile::copy(src, dst)) {
                        updated++;
                        record.insert(rel, srcHash);
                        recordChanged = true;
                    } else
                        qWarning() << "PracticeKit: could not update" << src;
                    continue;
                }
                FS::ensureFilePathExists(dst);
                if (QFile::copy(src, dst)) {
                    added++;
                    record.insert(rel, srcHash);
                    recordChanged = true;
                } else
                    qWarning() << "PracticeKit: could not copy" << src;
            }
            if (recordChanged) {
                QFile f(recordPath);
                if (f.open(QIODevice::WriteOnly | QIODevice::Truncate))
                    f.write(QJsonDocument(record).toJson(QJsonDocument::Indented));
            }
            if (updated > 0)
                qInfo() << "PracticeKit: updated" << updated << "Live2D character files";
            if (added > 0)
                qInfo() << "PracticeKit: added" << added << "Live2D character files";
        }
        // the LangCore Live2D Studio page the HUD renders with (unpacked by the mod); replaced when the bundled one changed
        const QString studio = FS::PathCombine(dir, "live2d-studio.zip");
        if (!installedOf("live2dhud").isEmpty() && QFileInfo::exists(studio)) {
            const QString dst = FS::PathCombine(instance->gameRoot(), "live2d", "studio.zip");
            const QFileInfo have(dst);
            if (!have.exists() || have.size() != QFileInfo(studio).size()) {
                FS::ensureFilePathExists(dst);
                QFile::remove(dst);
                if (QFile::copy(studio, dst))
                    qInfo() << "PracticeKit: installed the Live2D studio page";
                else
                    qWarning() << "PracticeKit: could not copy" << studio;
            }
        }
    }

    // Resource packs exist since 1.6.1 (2013-06-25 snapshots). Older versions use texture packs: leave them alone.
    if (!released.isValid() || released < QDateTime(QDate(2013, 6, 1), QTime(0, 0), QTimeZone::utc()))
        return;

    // Pack order: NoHUD on top of VT_26.2.
    const QStringList packs = { "VT_26.2.zip", "NoHUD_by_1qmik_fixed.zip" };
    const QString packDir = instance->resourcePacksDir();
    FS::ensureFolderPathExists(packDir);
    for (const auto& name : packs) {
        const QString src = FS::PathCombine(dir, "resourcepacks", name);
        const QString dst = FS::PathCombine(packDir, name);
        if (QFileInfo::exists(src) && !QFileInfo::exists(dst)) {
            if (!QFile::copy(src, dst))
                qWarning() << "PracticeKit: could not copy" << src << "to" << dst;
        }
    }

    const QString options = FS::PathCombine(instance->gameRoot(), "options.txt");
    if (QFileInfo::exists(options))
        return;  // never override what the player already set

    // 17w43a (1.13 snapshots) switched to "file/<name>" entries listed bottom-to-top.
    const bool modern = released >= QDateTime(QDate(2017, 10, 25), QTime(0, 0), QTimeZone::utc());
    // 1.11 made language codes lowercase.
    const bool lowerLang = released >= QDateTime(QDate(2016, 11, 14), QTime(0, 0), QTimeZone::utc());
    QString list;
    if (modern)
        list = "[\"vanilla\",\"file/" + packs[0] + "\",\"file/" + packs[1] + "\"]";
    else
        list = "[\"" + packs[1] + "\",\"" + packs[0] + "\"]";

    QString text = "resourcePacks:" + list + "\n";
    text += QString("lang:%1\n").arg(lowerLang ? "ko_kr" : "ko_KR");
    FS::ensureFolderPathExists(instance->gameRoot());
    QFile f(options);
    if (f.open(QIODevice::WriteOnly | QIODevice::Text)) {
        f.write(text.toUtf8());
        f.close();
    }
}

}  // namespace PracticeKitDefaults
