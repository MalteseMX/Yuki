# syntax=docker/dockerfile:1.7

FROM golang:1-bookworm AS builder
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY *.go ./
RUN CGO_ENABLED=0 GOOS=linux go build -trimpath -ldflags="-s -w" -o /out/yuki-browser-gateway .

FROM gcr.io/distroless/static-debian12:nonroot AS runtime-base
WORKDIR /app
EXPOSE 8085
USER nonroot:nonroot
ENTRYPOINT ["/app/yuki-browser-gateway"]

# Target: prebuilt (used by CI with runner-cached Go static binary).
FROM runtime-base AS prebuilt
COPY yuki-browser-gateway /app/yuki-browser-gateway

# Default final target: from-source build.
FROM runtime-base AS build
COPY --from=builder /out/yuki-browser-gateway /app/yuki-browser-gateway
