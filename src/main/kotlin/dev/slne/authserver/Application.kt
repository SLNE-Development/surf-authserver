package dev.slne.authserver

import dev.slne.authserver.config.AuthServerConfig
import dev.slne.authserver.config.ConfigManager
import dev.slne.authserver.config.config
import dev.slne.authserver.server.configureSecurity
import dev.slne.authserver.server.configureSerialization
import dev.slne.authserver.server.routes.configureRouting
import io.ktor.server.application.*
import io.ktor.server.cio.*
import io.ktor.server.engine.*

fun main() {
    ConfigManager.load()

    embeddedServer(
        factory = CIO,
        port = config[AuthServerConfig.port],
        host = config[AuthServerConfig.host],
        module = Application::module
    ).start(wait = true)
}

fun Application.module() {
    configureSerialization()
    configureSecurity()
    configureRouting()
}
