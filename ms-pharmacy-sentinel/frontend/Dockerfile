FROM node:22-alpine AS build
WORKDIR /app
ARG VITE_OAUTH_CLIENT_ID=pharmacy-sentinel
ARG VITE_IDENTITY_GATEWAY_URL=http://localhost:8080
ARG VITE_OAUTH_REDIRECT_URI=http://localhost:5173/auth/callback
ARG VITE_OAUTH_POST_LOGOUT_REDIRECT_URI=http://localhost:5173/
ENV VITE_OAUTH_CLIENT_ID=$VITE_OAUTH_CLIENT_ID \
    VITE_IDENTITY_GATEWAY_URL=$VITE_IDENTITY_GATEWAY_URL \
    VITE_OAUTH_REDIRECT_URI=$VITE_OAUTH_REDIRECT_URI \
    VITE_OAUTH_POST_LOGOUT_REDIRECT_URI=$VITE_OAUTH_POST_LOGOUT_REDIRECT_URI
COPY package.json ./
RUN npm install --no-audit --no-fund
COPY index.html vite.config.js ./
COPY src ./src
RUN npm run build

FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
