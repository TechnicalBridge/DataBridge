FROM caddy:2.11.6-builder AS build
RUN GOMAXPROCS=2 xcaddy build v2.11.6 --with github.com/corazawaf/coraza-caddy/v2@v2.6.2
FROM caddy:2.11.6-alpine
COPY --from=build /usr/bin/caddy /usr/bin/caddy
