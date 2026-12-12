# ============================================================================
# MenteNova - Caddy con el módulo de límite de peticiones por IP.
# La imagen oficial de Caddy no incluye "rate_limit": se compila con xcaddy.
# Versiones fijas para que la imagen sea reproducible.
# ============================================================================

FROM caddy:2.11-builder AS construccion
RUN xcaddy build --with github.com/mholt/caddy-ratelimit@v0.1.0

FROM caddy:2.11
COPY --from=construccion /usr/bin/caddy /usr/bin/caddy
COPY Caddyfile /etc/caddy/Caddyfile
RUN caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile
