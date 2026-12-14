FROM golang:1.24-alpine AS build
WORKDIR /app
COPY go.mod go.sum ./
RUN go mod download
COPY . .
RUN CGO_ENABLED=0 go build -o /collector ./cmd/collector

FROM alpine:3.21
RUN apk add --no-cache ca-certificates
COPY --from=build /collector /usr/local/bin/collector
ENTRYPOINT ["/usr/local/bin/collector"]
