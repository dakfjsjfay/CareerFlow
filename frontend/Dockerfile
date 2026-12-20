# 前端镜像：Node 构建静态资源 → nginx 托管并对 /api 做反向代理
FROM node:20-alpine AS build
WORKDIR /build

COPY package.json package-lock.json ./
RUN npm ci

COPY . .
# 构建产物默认以相对路径 /api 请求后端，由 nginx 反代到 backend:8080
RUN npm run build

FROM nginx:1.27-alpine
ENV TZ=Asia/Shanghai
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /build/dist /usr/share/nginx/html

EXPOSE 80