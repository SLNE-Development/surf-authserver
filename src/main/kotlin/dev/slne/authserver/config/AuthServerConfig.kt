package dev.slne.authserver.config

import com.uchuhimo.konf.ConfigSpec

object AuthServerConfig : ConfigSpec("server") {
    val port by optional<Int>(8080, description = "Port to run the server on")
    val host by optional<String>("0.0.0.0", description = "Host to run the server on")
}