# 1단계: 빌드 (Node 24)
FROM node:24-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
# 카카오맵 JavaScript 키. .env.local 은 이미지에 들어오지 않아서(.dockerignore) docker-compose 가 넘겨줘요.
# Vite 는 VITE_ 로 시작하는 환경 변수를 빌드할 때 화면 코드에 넣어요. 비어 있으면 지도 자리에 안내 문구가 나와요
ARG VITE_KAKAO_JS_KEY=
ENV VITE_KAKAO_JS_KEY=$VITE_KAKAO_JS_KEY
RUN npm run build

# 2단계: nginx 로 화면 파일 서빙 + /api 는 backend 로 전달
FROM nginx:stable-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
