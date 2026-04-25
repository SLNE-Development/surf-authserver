package dev.slne.authserver.server.routes.profile

import dev.slne.authserver.server.routes.profile.minecraft.minecraft
import io.ktor.server.routing.*

fun Route.profile() {
    route("minecraft") { minecraft() }
}