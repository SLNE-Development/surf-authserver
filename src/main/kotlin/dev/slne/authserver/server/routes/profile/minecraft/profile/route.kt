package dev.slne.authserver.server.routes.profile.minecraft.profile

import dev.slne.authserver.server.routes.profile.minecraft.profile.lookup.lookup
import io.ktor.server.routing.*

fun Route.profile() {
    route("lookup") { lookup() }
}