FROM nginxinc/nginx-unprivileged:1.31.7-alpine@sha256:b5047b9b76845eac124358373c6852377c52e4b05834a47647e955dd91cb8f1e

USER root
RUN apk upgrade --no-cache
USER 101:101

COPY deploy/docker/web-ui.nginx.conf /etc/nginx/conf.d/default.conf
COPY src/web-ui/dist /usr/share/nginx/html
