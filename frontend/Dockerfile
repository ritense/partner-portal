FROM --platform=$BUILDPLATFORM node:24-alpine AS build

WORKDIR /app
COPY . .
ENV CI=true
RUN npm i -g pnpm@10 && pnpm i

RUN pnpm build

FROM nginx:stable-alpine-slim AS image

RUN rm /etc/nginx/conf.d/default.conf

COPY --from=build /app/dist /usr/share/nginx/html
COPY --from=build /app/conf/nginx.conf /etc/nginx/templates/nginx.conf.template
COPY --chmod=+x --from=build /app/entrypoint.sh /docker-entrypoint.d/entrypoint.sh

# The nginx entrypoint runs envsubst over the template. Restrict substitution to the deploy-time
# backend vars so nginx runtime variables ($cspNonce, $request_id, $host, $uri, ...) are left intact.
ENV NGINX_ENVSUBST_FILTER="^(BACKEND_HOST|BACKEND_PORT)$"

EXPOSE 3000

LABEL org.opencontainers.image.description="Partnerportaal Frontend."

CMD ["nginx", "-g", "daemon off;"]
