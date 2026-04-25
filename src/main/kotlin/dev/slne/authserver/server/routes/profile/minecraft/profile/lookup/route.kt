package dev.slne.authserver.server.routes.profile.minecraft.profile.lookup

import dev.slne.authserver.server.routes.profile.minecraft.profile.lookup.name.lookupName
import io.ktor.server.routing.*

fun Route.lookup() {
    route("name") { lookupName() }
}