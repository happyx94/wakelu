# Wakelu Link server (Lu Labs) — Node 24, zero npm dependencies.
FROM node:24-alpine
ENV NODE_ENV=production PORT=8805 WAKELU_DB=/data/wakelu.db NODE_OPTIONS=--disable-warning=ExperimentalWarning
# Dedicated uid (10805), chosen so that no host user owns it.
RUN addgroup -S -g 10805 wakelu && adduser -S -D -H -u 10805 -G wakelu wakelu
WORKDIR /app
COPY package.json ./
COPY src/ ./src/
COPY bin/ ./bin/
RUN chmod -R u=rwX,go=rX /app && chmod 755 /app/bin/wakelu-admin && ln -s /app/bin/wakelu-admin /usr/local/bin/wakelu-admin \
 && chmod -R a-w /app
USER 10805:10805
EXPOSE 8805
# v1.4 R-S8 liveness: HTTP GET /livez on the container's own loopback (the server answers it only from 127.0.0.1 / ::1 and runs
# a DB query; tunnel traffic arrives from the Docker bridge and gets the normal auth chain). A wedged event loop fails it
# within 3 s; the in-process watchdog (src/watchdog.js) exits on a > 10 s lag so --restart brings the container back.
HEALTHCHECK --interval=60s --timeout=3s --start-period=10s --start-interval=2s --retries=3 \
  CMD wget -q -T 2 -O /dev/null http://127.0.0.1:8805/livez || exit 1
CMD ["node", "src/server.js"]
