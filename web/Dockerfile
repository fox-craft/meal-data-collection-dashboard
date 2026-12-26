FROM node:26-alpine AS deps
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund

FROM node:26-alpine AS build
WORKDIR /app
ENV NEXT_TELEMETRY_DISABLED=1
COPY --from=deps /app/node_modules ./node_modules
COPY . .
# map settings are fixed into the pages at build time
ARG NEXT_PUBLIC_MAP_STYLE
ARG NEXT_PUBLIC_BOUNDARIES_URL
ENV NEXT_PUBLIC_MAP_STYLE=$NEXT_PUBLIC_MAP_STYLE NEXT_PUBLIC_BOUNDARIES_URL=$NEXT_PUBLIC_BOUNDARIES_URL
RUN npm run build

FROM node:26-alpine
WORKDIR /app
ENV NODE_ENV=production NEXT_TELEMETRY_DISABLED=1 PORT=3000 HOSTNAME=0.0.0.0
RUN adduser -S -u 1001 icca
COPY --from=build /app/.next/standalone ./
COPY --from=build /app/.next/static ./.next/static
COPY --from=build /app/public ./public
# Next writes optimised images here at runtime
RUN mkdir -p .next/cache && chown icca .next/cache
USER icca
EXPOSE 3000
CMD ["node", "server.js"]
