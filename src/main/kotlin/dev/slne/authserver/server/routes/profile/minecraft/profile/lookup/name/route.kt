package dev.slne.authserver.server.routes.profile.minecraft.profile.lookup.name

import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

fun Route.lookupName() {
    get("/{name}") {
        println("[] Lookup name: ${call.parameters["name"]}")
        call.respondText("Hello, ${call.parameters["name"]}")
    }
}