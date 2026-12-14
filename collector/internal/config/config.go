package config

import (
	"fmt"
	"os"
	"strconv"
	"time"
)

type Config struct {
	DatabaseURL         string
	TelegramAPIID       int
	TelegramAPIHash     string
	TelegramPhone       string
	TelegramSessionPath string
	BatchLimit          int
	PollInterval        time.Duration
	RetentionDays       int
	FloodWaitMax        time.Duration
	RunOnce             bool
}

func LoadFromEnv() (Config, error) {
	cfg := Config{
		DatabaseURL:         envOrDefault("DATABASE_URL", "postgres://docker:vbr5fOABlOVBY7HJif2H@localhost:5432/intelligence?sslmode=disable"),
		TelegramAPIHash:     os.Getenv("TELEGRAM_API_HASH"),
		TelegramPhone:       os.Getenv("TELEGRAM_PHONE"),
		TelegramSessionPath: envOrDefault("TELEGRAM_SESSION_PATH", "collector.session.json"),
		BatchLimit:          envIntOrDefault("COLLECTOR_BATCH_LIMIT", 100),
		PollInterval:        envDurationOrDefault("COLLECTOR_POLL_INTERVAL", 60*time.Second),
		RetentionDays:       envIntOrDefault("RETENTION_DAYS", 90),
		FloodWaitMax:        envDurationOrDefault("COLLECTOR_FLOOD_WAIT_MAX", 60*time.Second),
		RunOnce:             os.Getenv("COLLECTOR_RUN_ONCE") == "true",
	}

	if rawID := os.Getenv("TELEGRAM_API_ID"); rawID != "" {
		id, err := strconv.Atoi(rawID)
		if err != nil {
			return Config{}, fmt.Errorf("invalid TELEGRAM_API_ID: %w", err)
		}
		cfg.TelegramAPIID = id
	}
	if cfg.BatchLimit <= 0 {
		return Config{}, fmt.Errorf("COLLECTOR_BATCH_LIMIT must be > 0")
	}
	if cfg.RetentionDays <= 0 {
		return Config{}, fmt.Errorf("RETENTION_DAYS must be > 0")
	}
	return cfg, nil
}

func envOrDefault(key, fallback string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return fallback
}

func envIntOrDefault(key string, fallback int) int {
	raw := os.Getenv(key)
	if raw == "" {
		return fallback
	}
	v, err := strconv.Atoi(raw)
	if err != nil {
		return fallback
	}
	return v
}

func envDurationOrDefault(key string, fallback time.Duration) time.Duration {
	raw := os.Getenv(key)
	if raw == "" {
		return fallback
	}
	d, err := time.ParseDuration(raw)
	if err != nil {
		return fallback
	}
	return d
}
