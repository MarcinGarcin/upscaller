FROM nginx:1.27-alpine
ENV API_UPSTREAM=http://api-gateway:8080 \
    API_URL="" \
    API_CONNECT_SRC=""
COPY docker/default.conf.template /etc/nginx/templates/default.conf.template
COPY docker/40-config-js.sh /docker-entrypoint.d/40-config-js.sh
RUN chmod +x /docker-entrypoint.d/40-config-js.sh
COPY index.html config.js /usr/share/nginx/html/
COPY css /usr/share/nginx/html/css
COPY js /usr/share/nginx/html/js
EXPOSE 80
HEALTHCHECK --interval=10s --timeout=3s CMD wget -q -O /dev/null http://127.0.0.1/healthz || exit 1
