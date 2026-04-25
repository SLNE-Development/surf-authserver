package dev.slne.authserver.server.routes.profile.minecraft

import dev.slne.authserver.server.routes.profile.minecraft.profile.profile
import io.ktor.server.routing.*

fun Route.minecraft() {
    route("profile") { profile() }
}