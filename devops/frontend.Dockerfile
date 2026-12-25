FROM node:24-alpine AS builder
WORKDIR /build
RUN npm install -g pnpm@11.25.0
COPY frontend/package.json frontend/pnpm-lock.yaml frontend/pnpm-workspace.yaml ./
RUN pnpm install --frozen-lockfile
COPY frontend ./
RUN pnpm run build

FROM nginxinc/nginx-unprivileged:stable-alpine AS runtime
COPY devops/frontend.nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=builder /build/build/dist /usr/share/nginx/html
EXPOSE 8080
