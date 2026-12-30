# Deploy with Coolify

These steps apply to Coolify 4.7. They run the published image as a Docker Compose resource.

Use a Compose resource rather than a "Docker Image" resource. Coolify gives a Docker Image resource a
public domain by default, and with a mapped port it stops the old container before it pulls the new
image. Nobody can log in during that time.

The examples assume that `10.0.0.5` is the private address of the Coolify server. Replace it with
yours.

## 1. Create the resource

1. Open your project and environment, and select **+ New** > **Docker Compose**.
2. Paste this file:

   ```yaml
   services:
     authserver:
       image: ghcr.io/slne-development/surf-authserver:latest
       pull_policy: always
       environment:
         AUTHSERVER_PUBLIC_URL: ${AUTHSERVER_PUBLIC_URL:?}
         AUTHSERVER_MOJANG_LOOKUPS_PER_MINUTE: ${AUTHSERVER_MOJANG_LOOKUPS_PER_MINUTE:-75}
         AUTHSERVER_PROFILE_CACHE_FRESH_FOR: ${AUTHSERVER_PROFILE_CACHE_FRESH_FOR:-30m}
         AUTHSERVER_PROFILE_CACHE_STALE_FOR: ${AUTHSERVER_PROFILE_CACHE_STALE_FOR:-24h}
       ports:
         - "10.0.0.5:8090:8080"
       read_only: true
       cap_drop:
         - ALL
       security_opt:
         - no-new-privileges:true
       mem_limit: 192m
   ```

3. Select **Create service**.

The host port is 8090, because Coolify's own proxy occupies port 8080. Use it in the startup flags of
the game servers as well.

Keep `:?` without a message. Coolify would store the message as the value of the variable.

## 2. Configure and deploy

1. Under **Configuration** > **Environment Variables**, set `AUTHSERVER_PUBLIC_URL` to
   `http://10.0.0.5:8090`.
2. Do not add a domain. The service decides who may log in and must not be reachable from the
   internet.
3. Select **Deploy**.

The image has its own health check, so Coolify needs no further settings to show the status.

## 3. Check that it works

On a server in the private network:

```sh
curl http://10.0.0.5:8090/actuator/health
curl http://10.0.0.5:8090/minecraft/client
```

The first command returns `{"status":"UP"}`. The second returns a document whose `verify` entry points
to `http://10.0.0.5:8090`. If it points elsewhere, correct `AUTHSERVER_PUBLIC_URL` and restart.

From outside the private network, port 8090 must not answer. Docker publishes ports past UFW, so
restrict the port in the firewall of your hosting provider if the address is reachable from outside.

Then set the startup flags of your [Velocity and Paper servers](../README.md#connect-the-servers).
Use the private address there as well, even for servers on the same machine. In a container,
`127.0.0.1` is the container itself.

## Pull a private image

If the package on GitHub is private, the server has to log in once:

1. On GitHub, create a classic personal access token with the scope `read:packages`.
2. In Coolify, open **Servers** > your server > **Registries**, select **Log in**, and choose GHCR.

## Deploy new versions automatically

1. In Coolify, open **Settings** > **Advanced** and enable **API access**.
2. Under **Keys & Tokens** > **API Tokens**, create a token that has only the **Deploy** permission.
3. Copy the **Deploy webhook URL** from the **Webhooks** page of the resource.
4. On GitHub, store both as repository secrets `COOLIFY_TOKEN` and `COOLIFY_WEBHOOK`.
5. Append this step to the `image` job in `.github/workflows/build.yml`:

   ```yaml
         - name: Deploy to Coolify
           if: github.ref == 'refs/heads/master'
           run: |
             curl --fail --request POST "$COOLIFY_WEBHOOK" \
               --header "Authorization: Bearer $COOLIFY_TOKEN"
           env:
             COOLIFY_WEBHOOK: ${{ secrets.COOLIFY_WEBHOOK }}
             COOLIFY_TOKEN: ${{ secrets.COOLIFY_TOKEN }}
   ```

GitHub must be able to reach your Coolify instance for this. Each deployment restarts the service and
empties its cache. Logins fail while it restarts, usually for a few seconds, so deploy at a quiet time.

## Two servers with automatic failover

Two instances on two physical servers can share one internal name, such as `minecraftauth.slne.dev`.
Cloudflare sends requests to one of them and switches to the other when a server or its internet
connection fails. The name leads to a private address that only devices in your Cloudflare One network
(WARP or Mesh) can reach, so no port is open to the internet.

Each server runs the auth server and a `cloudflared` container. Both `cloudflared` containers belong to
the same tunnel, which makes them replicas of each other.

```
game server -> WARP -> Cloudflare -> cloudflared on server A -> auth server on A
                                 \-> cloudflared on server B -> auth server on B
```

The examples use the address `10.254.80.90`. Any private address works that is unused on all your
machines. Check it on each of them: `ip route get 10.254.80.90` must show the default gateway.

### Create the tunnel

In the Cloudflare dashboard, open **Networking** > **Tunnels** and create a tunnel. Copy the token from
the installation command. Do not run that command.

### Deploy it on both servers

Create one Docker Compose resource per server with this file. It is the same on both:

```yaml
services:
  authserver:
    image: ghcr.io/slne-development/surf-authserver:latest
    pull_policy: always
    restart: always
    network_mode: host
    environment:
      SERVER_ADDRESS: 10.254.80.90
      SERVER_PORT: 8090
      AUTHSERVER_PUBLIC_URL: http://minecraftauth.slne.dev:8090
    read_only: true
    cap_drop:
      - ALL
    security_opt:
      - no-new-privileges:true
    mem_limit: 192m

  cloudflared:
    image: cloudflare/cloudflared:latest
    restart: always
    command: ["tunnel", "--no-autoupdate", "run"]
    environment:
      TUNNEL_TOKEN: ${TUNNEL_TOKEN:?}
      TUNNEL_TRANSPORT_PROTOCOL: http2
      TUNNEL_METRICS: 127.0.0.1:20241
    healthcheck:
      test: ["CMD", "cloudflared", "tunnel", "ready"]
      interval: 10s
      timeout: 5s
      start_period: 30s
    networks:
      - authserver
    depends_on:
      authserver:
        condition: service_healthy

networks:
  authserver:
    ipam:
      config:
        - subnet: 10.254.80.88/29
          gateway: 10.254.80.90
```

- Set `TUNNEL_TOKEN` to the same token in both resources.
- The gateway of the Docker network gives the server the private address. The auth server listens only
  there. Do not remove `SERVER_ADDRESS`: without it, a container in the host network listens on all
  public addresses.
- `http2` connects the tunnel over TCP. By default, `cloudflared` tries UDP first. Where a firewall
  blocks UDP port 7844, a restarted server would then be missing from the tunnel for minutes.
- The health check of `cloudflared` succeeds only while the tunnel is connected. It asks the address in
  `TUNNEL_METRICS`. Without this check, Coolify reports "no healthcheck" for the whole resource.

Then check on each server:

```sh
curl http://10.254.80.90:8090/actuator/health
```

After both deployments, the tunnel in the Cloudflare dashboard shows two connected replicas.

### Route the address through Cloudflare

1. Under **Networking** > **Routes**, create a **Tunnel CIDR** route for `10.254.80.90/32` to the tunnel.
2. In the DNS settings of the domain, add an `A` record for `minecraftauth` with the value
   `10.254.80.90`. Set it to **DNS only**.
3. In the device profile of your servers, send `10.254.80.90/32` through WARP. With split tunnels in
   Include mode, add the address. In Exclude mode, remove the range that contains it. Do not switch the
   mode, because that resets the existing entries.
4. Under **Traffic controls** > **Traffic settings** > **Proxy and inspection**, let the Secure Web
   Gateway proxy TCP.

Do not use a private hostname route instead. It works only if WARP also handles DNS, not in the mode
`TunnelOnly`.

By default, every device in your Cloudflare One network can reach the service. Restrict it to your
servers with a Gateway network policy.

### Connect the game servers

Every machine with game servers has to be in your Cloudflare One network. Check from a game server
machine other than the two servers, because those answer themselves:

```sh
ip route get 10.254.80.90
curl http://minecraftauth.slne.dev:8090/actuator/health
```

The first command must show `dev CloudflareWARP`. A new device profile can take a few minutes to reach
the machine.

Then copy the flags of your server type into its startup command, before `-jar`, and restart it.

Velocity:

```
-Dmojang.sessionserver=http://minecraftauth.slne.dev:8090/session/minecraft/hasJoined -Dminecraft.api.discovery.host=http://minecraftauth.slne.dev:8090/minecraft/client
```

Paper, Folia and Canvas from Minecraft 26.3, and Minestom with surf-api from 3.54.3:

```
-Dminecraft.api.discovery.host=http://minecraftauth.slne.dev:8090/minecraft/client
```

[Connect the servers](../README.md#connect-the-servers) lists the flags of older versions and of
Minestom without surf-api.

Game servers in containers must use the network of the host. From a Docker bridge network, the address
did not answer in a test.

### What switches over and what does not

| Failure | What happens |
| --- | --- |
| Server off, or its internet connection lost | Cloudflare uses the other replica. |
| Auth server crashes | Docker restarts it. In a test, it answered again after 0.4 seconds. |
| Auth server runs but does not answer | No switch: Cloudflare checks the tunnel, not the service behind it. |
| Mojang limits one server's address | No switch. Cached profiles stay available, logins on that instance fail. |
| Both servers off, or Cloudflare itself fails | Nobody can log in. Game servers do not fall back to Mojang. |

Game servers on the same machine as an auth server always use that one and do not switch.

Test it before you rely on it: stop the resource on one server, and check from a game server that
`/actuator/health` still answers.

Deploy a new version on one server first, and on the other only after the tunnel shows two replicas
again. Test the login before you restart a proxy with players on it. The answer must be `204`:

```sh
curl -o /dev/null -w '%{http_code}\n' \
  'http://10.254.80.90:8090/session/minecraft/hasJoined?username=test&serverId=0123456789ABCDEFGHIJKLMNOPQRSTUV01234567'
```

## Several IP addresses on one server

If the server has several public IPv4 addresses, the auth server can send its requests to Mojang from
all of them in turn. [Use several IP addresses](../README.md#use-several-ip-addresses) explains the
behavior. The game servers keep using one name.

### Prepare the addresses

Every address has to be configured on the server. At OVH, add each additional address with the netmask
`/32` to the main interface, as described in
[OVH's guide to IP aliasing](https://github.com/ovh/docs/blob/develop/pages/bare_metal_cloud/dedicated_servers/network_ipaliasing/guide.en-gb.md).
Then check every address on the server:

```sh
curl --interface 203.0.113.11 -sS -o /dev/null -w '%{http_code}\n' \
  'https://sessionserver.mojang.com/session/minecraft/hasJoined?username=test&serverId=1a'
```

It prints `204`. If it hangs, the address is not set up correctly, and logins sent from it would fail.

### Change the Compose file

The auth server has to use the network of the host, as in
[Two servers with automatic failover](#two-servers-with-automatic-failover). Add this line to its
`environment` there:

```yaml
      AUTHSERVER_MOJANG_SOURCE_ADDRESSES: ${AUTHSERVER_MOJANG_SOURCE_ADDRESSES:?}
```

Set the variable to the addresses of this server, separated by commas. The value differs between your
servers.

To see how many requests leave from each address, open
`/actuator/metrics/authserver.mojang.requests` and filter by `?tag=source:203.0.113.11`.

## A separate instance for bots

To let bots join a development server, create a second resource from the same file with these changes:

- Map another port, for example `"10.0.0.5:8091:8080"`, and set `AUTHSERVER_PUBLIC_URL` to match.
- Add `AUTHSERVER_OFFLINE_PLAYERS_ENABLED: "true"` to `environment`.

Connect only the development server to it. Anyone can join under any name there.
