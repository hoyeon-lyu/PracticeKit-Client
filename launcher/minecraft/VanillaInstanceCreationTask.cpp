#include "VanillaInstanceCreationTask.h"

#include <utility>

#include "FileSystem.h"
#include "PracticeKitDefaults.h"
#include "minecraft/MinecraftInstance.h"
#include "minecraft/PackProfile.h"
#include "settings/INISettingsObject.h"

VanillaCreationTask::VanillaCreationTask(BaseVersion::Ptr version, QString loader, BaseVersion::Ptr loaderVersion)
    : m_version(std::move(version)), m_usingLoader(true), m_loader(std::move(loader)), m_loaderVersion(std::move(loaderVersion))
{}

void VanillaCreationTask::executeTask()
{
    setStatus(tr("Creating instance from version %1").arg(m_version->name()));
    m_practiceKit = PracticeKitDefaults::supportsVersion(m_version->descriptor()) &&
                    (!m_usingLoader || m_loader == "net.fabricmc.fabric-loader");

    m_instance = std::make_unique<MinecraftInstance>(
        m_globalSettings, std::make_unique<INISettingsObject>(FS::PathCombine(m_stagingPath, "instance.cfg")), m_stagingPath);
    {
        const SettingsObject::Lock lock(m_instance->settings());

        auto* components = m_instance->getPackProfile();
        components->buildingFromScratch();
        components->setComponentVersion("net.minecraft", m_version->descriptor(), true);
        if (m_usingLoader) {
            components->setComponentVersion(m_loader, m_loaderVersion->descriptor());
        } else if (m_practiceKit) {
            // PracticeKit Client: a new instance of a version the built-in mods support gets Fabric and the default mods
            components->setComponentVersion("net.fabricmc.fabric-loader", "0.20.1");
        }

        m_instance->setName(name());
        m_instance->setIconKey(m_instIcon);

        components->saveNow();
    }

    if (m_practiceKit) {
        m_defaultMods = PracticeKitDefaults::defaultModsTask(m_version->descriptor(), m_instance->modsRoot());
        connect(m_defaultMods.get(), &Task::finished, this, [this] {
            PracticeKitDefaults::applyToInstance(m_instance.get());  // Live2D characters, resource packs
            downloadFiles(m_instance.get());
        });
        propagateFromOther(m_defaultMods.get());
        m_defaultMods->start();
        return;
    }
    downloadFiles(m_instance.get());
}
