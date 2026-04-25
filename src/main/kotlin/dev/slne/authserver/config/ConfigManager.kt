package dev.slne.authserver.config

import com.uchuhimo.konf.Config
import com.uchuhimo.konf.source.yaml
import com.uchuhimo.konf.source.yaml.toYaml
import java.io.File

object ConfigManager {
    lateinit var config: Config
        private set

    private val configFile = File("config.yml")

    fun load() {
        val config = Config {
            addSpec(AuthServerConfig)
        }

        if (!configFile.exists()) {
            config.toYaml.toFile(configFile)
        }

        this.config = config
            .from.yaml.file("config.yml")
            .from.systemProperties()
    }
}

val config: Config get() = ConfigManager.config