# surf-authserver

A small service between your Minecraft servers and Mojang. All servers ask this service for logins,
profiles and names, and the service asks Mojang once for all of them.

It exists because Mojang limits requests per IP address. The
[Minecraft Wiki](https://minecraft.wiki/w/Mojang_API) puts the limit for profiles at about 200
requests per 2 minutes, which a network with many servers behind one address exceeds quickly.

## What it does

| Request | Behavior |
| --- | --- |
| Login (`hasJoined`) | Always goes to Mojang and is never cached or throttled. One retry if Mojang fails, then `503`. After a `429`, it retries only from another [source address](#use-several-ip-addresses). |
| Profile and skin | Served from memory for 30 minutes. If Mojang is limited or down, up to 24 hours old. |
| Name and UUID lookup | Same as profiles. |
| Unknown player | Remembered for 5 minutes. |
| NPC and offline UUIDs | Answered as unknown without asking Mojang. |

Every login also refreshes the cached profile, so skins of online players cost no extra request.

After a `429`, the service stops asking that endpoint for as long as Mojang
requests, but at most 10 minutes. If Mojang names no time, it waits one minute. It also limits its own
lookups to 75 per minute to stay below the limit.

## Run it

Put a file called `.env` next to `compose.yml`:

```
AUTHSERVER_PUBLIC_URL=http://10.0.0.5:8080
AUTHSERVER_BIND_ADDRESS=10.0.0.5
```

Then start the service. The same command updates it later:

```sh
docker compose pull && docker compose up -d
```

`AUTHSERVER_PUBLIC_URL` is the URL the game servers use. Start the service before the game servers.

To run it in Coolify, see [docs/coolify.md](docs/coolify.md).

### Keep it private

**The service must not be reachable from the internet.** It has no login of its own:

- Anyone who can reach it can send requests to Mojang through it. That uses up your rate limit, and
  your players can no longer log in.
- Game servers trust its answers about who a player is, and the connection is not encrypted. Whoever
  can change the traffic decides who may log in.

Bind it to a private address, as in the example above, and give it no public domain. If the machine
has a public address, block port 8080 in the firewall of your hosting provider: Docker publishes ports
past UFW. From outside your network, this command must fail:

```sh
curl --max-time 5 http://<public address>:8080/actuator/health
```

### Use several IP addresses

Mojang counts requests per IP address. If the machine has more than one, the service can use them all:

```
AUTHSERVER_MOJANG_SOURCE_ADDRESSES=203.0.113.10,203.0.113.11,203.0.113.12
```

Requests then go out from these addresses in turn. Each address has its own limit of
`AUTHSERVER_MOJANG_LOOKUPS_PER_MINUTE`, and all share one cache. If Mojang limits an address, the service
repeats the request from another one and avoids the limited address until its pause ends. The game
servers notice nothing of this; they keep asking the one auth server.

The addresses must be configured on the machine, and the container must run in the network of the host:
in Docker's own network, all requests leave from the same address. A host container also listens on
the public addresses, so bind the service to an internal one with `SERVER_ADDRESS`. The
[Coolify guide](docs/coolify.md#several-ip-addresses-on-one-server) has a complete example.

Treat this as reserve, not as a replacement for the cache: Mojang may see it as working around the
limit and block all addresses.

### Survive a failure

If the service is down, nobody can log in; players who are online stay online. Run one instance on
every machine that hosts game servers, and point the servers on that machine to it:

- If a machine fails, it takes only its own servers with it.
- Each instance has its own cache and needs no connection to the others.
- If the machines have different public addresses, each has its own Mojang rate limit. Behind one
  shared address, divide `AUTHSERVER_MOJANG_LOOKUPS_PER_MINUTE` by the number of instances.

With Cloudflare Tunnel, two servers can also share one internal name that switches automatically. See
[Two servers with automatic failover](docs/coolify.md#two-servers-with-automatic-failover).

Two addresses in DNS do not help: the Java HTTP clients of Paper and Velocity try only the first one.
To switch between instances without Cloudflare, put HAProxy on every machine, with the local instance first and
another one as backup:

```
defaults
    mode http
    timeout connect 1s
    timeout client 30s
    timeout server 10s

frontend authserver
    bind 10.0.0.5:8079
    default_backend authservers

backend authservers
    option httpchk GET /actuator/health
    option redispatch
    server local 10.0.0.5:8080 check inter 2s fall 2
    server other 10.0.0.6:8080 check inter 2s fall 2 backup
```

The game servers then use port 8079, and `AUTHSERVER_PUBLIC_URL` has to name that port, too.
In a test with ten logins per second, killing the local instance made one login fail.

## Connect the servers

Copy the flags of your server type into its startup command, before `-jar`, and restart it. Replace
`http://10.0.0.5:8080` with the value of `AUTHSERVER_PUBLIC_URL`. Without the flags, everything talks to
Mojang directly.

### Velocity

```
-Dmojang.sessionserver=http://10.0.0.5:8080/session/minecraft/hasJoined -Dminecraft.api.discovery.host=http://10.0.0.5:8080/minecraft/client
```

The first flag is for logins, the second for lookups by plugins.

### Paper, Folia and Canvas from Minecraft 26.3

```
-Dminecraft.api.discovery.host=http://10.0.0.5:8080/minecraft/client
```

### Paper, Folia and Canvas up to Minecraft 26.2

```
-Dminecraft.api.session.host=http://10.0.0.5:8080 -Dminecraft.api.services.host=http://10.0.0.5:8080 -Dminecraft.api.profiles.host=http://10.0.0.5:8080 -Dminecraft.api.discovery.host=http://10.0.0.5:8080/minecraft/client
```

The server ignores the first three flags unless all of them are set. The last one is for lookups by
plugins.

### Minestom with surf-api from 3.54.3

```
-Dminecraft.api.discovery.host=http://10.0.0.5:8080/minecraft/client
```

### Minestom without surf-api

```
-Dminestom.auth.url=http://10.0.0.5:8080/session/minecraft/hasJoined
```

This covers logins only. Minestom's own skin and profile lookups still go to Mojang.

### Plugins

Plugins send their lookups here if they use surf-api from 3.54.2 or surf-core from 3.4.1. Both read
`minecraft.api.discovery.host`.

## Let bots join a development server

By default only players that Mojang confirms can join. To admit everyone else as well, start a
separate instance for the development server. It listens on `127.0.0.1:8081` and runs next to the
production instance:

```sh
docker compose -f compose.dev.yml up -d
```

Players that Mojang does not confirm then join under the UUID of the vanilla offline mode. They
cannot take over the UUID of a real player, but they can use any name. Never connect a production
server to such an instance. The service logs a warning at startup when this mode is on.

## Settings

| Environment variable | Default | Meaning |
| --- | --- | --- |
| `AUTHSERVER_PUBLIC_URL` | `http://localhost:8080` | URL the game servers use |
| `AUTHSERVER_OFFLINE_PLAYERS_ENABLED` | `false` | Admit players without a Mojang account |
| `AUTHSERVER_MOJANG_LOOKUPS_PER_MINUTE` | `75` | Highest average rate of lookups sent to Mojang, per source address |
| `AUTHSERVER_MOJANG_SOURCE_ADDRESSES` | | IPv4 addresses to send requests to Mojang from, separated by commas |
| `AUTHSERVER_PROFILE_CACHE_FRESH_FOR` | `30m` | Age up to which an entry is served without asking Mojang |
| `AUTHSERVER_PROFILE_CACHE_STALE_FOR` | `24h` | Age up to which an entry is served if Mojang cannot answer |
| `AUTHSERVER_PROFILE_CACHE_MAXIMUM_SIZE` | `10000` | Entries per cache |

The heap of the native image is limited to 64 MB, which suits the default cache size. A profile takes
about 2 KB. For a larger cache, set `command: ["-Xmx256m"]` and a higher `mem_limit` in
`compose.yml`.

## Monitor it

- `/actuator/health` reports whether the service runs.
- `/actuator/metrics/authserver.mojang.requests` counts the requests to Mojang by endpoint, source
  address and outcome: `found`, `missing`, `rate_limited`, `timed_out` or `failed`. For example,
  `?tag=endpoint:login&tag=outcome:rate_limited` counts the logins that Mojang limited.
- `/actuator/metrics/authserver.cached.profiles` counts the profiles answered from memory without
  involving Spring. These requests are missing from `http.server.requests`.
- `/actuator/metrics/authserver.mojang.held.back` counts the lookups that the service did not send in
  order to stay below the limit. If it grows steadily, raise the cache times.

## Performance

Measured in December 2026 on two AMD EPYC vCPUs, with 128 connections that request a cached profile:

| | Requests/s | Peak memory |
| --- | --- | --- |
| Native image (default) | 91,000 to 120,000 | 27 MB |
| JVM image, warmed up | 82,000 to 155,000 | 149 MB |
| Spring alone, without the shortcut | 22,000 | |
| For comparison: a minimal Rust server (hyper) | 123,000 to 159,000 | 5 MB |
| For comparison: nginx with a fixed answer | 153,000 to 244,000 | 12 MB |

- **Shortcut:** `CachedProfileHandler` answers cached profiles in the Netty pipeline, before Spring
  sees the request. Everything else takes the normal path.
- **Native image:** It starts in less than 0.1 seconds, the JVM image in about 1 second.
- **Logins:** Their speed depends on Mojang. The service adds 1 to 2 ms.
- **Virtual threads:** A variant with blocking code on virtual threads was no faster and needed more
  CPU and memory, because Netty already waits for Mojang without blocking.

The service targets Java 25, the version that GraalVM's native image supports.

## Build it

```sh
./gradlew test
docker build --target native -t surf-authserver .
docker build --target jvm -t surf-authserver:jvm .
```

The native build takes several minutes, because it compiles twice: `TrainingRun` first puts an
instrumented version under load, and the profile it records then guides the optimized version. The
result needs a CPU with AVX2.

The build uses Oracle GraalVM, because the Community Edition has no profile-guided optimization. Its
[license](https://www.graalvm.org/faq/) allows use in production and free redistribution.

If a virus scanner or proxy on your machine inspects HTTPS, the build cannot verify certificates.
Derive an image from the default `BUILD_IMAGE` in the `Dockerfile` that trusts its root certificate,
and pass it with `--build-arg BUILD_IMAGE=<image>`. Do not publish the result: the native image embeds
the certificates of its build image.
