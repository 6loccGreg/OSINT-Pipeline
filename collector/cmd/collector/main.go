package main

import (
	"bufio"
	"context"
	"fmt"
	"log"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"

	"github.com/6loccgreg/telegram-intelligence/collector/internal/config"
	"github.com/6loccgreg/telegram-intelligence/collector/internal/ingest"
	"github.com/6loccgreg/telegram-intelligence/collector/internal/store"
	tgsrc "github.com/6loccgreg/telegram-intelligence/collector/internal/telegram"
	"github.com/gotd/td/telegram/auth"
	"github.com/gotd/td/tg"
	"github.com/jackc/pgx/v5/pgxpool"
)

type terminalAuth struct {
	phone string
}

func (a terminalAuth) Phone(_ context.Context) (string, error) {
	if strings.TrimSpace(a.phone) != "" {
		return strings.TrimSpace(a.phone), nil
	}
	return promptLine("Enter Telegram phone number (international format, e.g. +41...): ")
}

func (a terminalAuth) Password(_ context.Context) (string, error) {
	return promptLine("Enter Telegram 2FA password: ")
}

func (a terminalAuth) Code(_ context.Context, _ *tg.AuthSentCode) (string, error) {
	return promptLine("Enter Telegram OTP code: ")
}

func (a terminalAuth) AcceptTermsOfService(_ context.Context, _ tg.HelpTermsOfService) error {
	return nil
}

func (a terminalAuth) SignUp(_ context.Context) (auth.UserInfo, error) {
	return auth.UserInfo{}, fmt.Errorf("sign-up is not supported by collector")
}

func promptLine(label string) (string, error) {
	fmt.Print(label)
	line, err := bufio.NewReader(os.Stdin).ReadString('\n')
	if err != nil {
		return "", err
	}
	return strings.TrimSpace(line), nil
}

func main() {
	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer stop()

	cfg, err := config.LoadFromEnv()
	if err != nil {
		log.Fatalf("config error: %v", err)
	}

	pool, err := pgxpool.New(ctx, cfg.DatabaseURL)
	if err != nil {
		log.Fatalf("postgres connect error: %v", err)
	}
	defer pool.Close()

	if err := pool.Ping(ctx); err != nil {
		log.Fatalf("postgres ping error: %v", err)
	}

	tgClient, err := tgsrc.NewGotdClient(cfg.TelegramAPIID, cfg.TelegramAPIHash, cfg.TelegramSessionPath)
	if err != nil {
		log.Fatalf("telegram client init error: %v", err)
	}

	pgStore := store.NewPostgresStore(pool)

	err = tgClient.Run(ctx, func(ctx context.Context) error {
		flow := auth.NewFlow(terminalAuth{phone: cfg.TelegramPhone}, auth.SendCodeOptions{})
		if err := tgClient.Auth().IfNecessary(ctx, flow); err != nil {
			return fmt.Errorf("telegram auth failed: %w", err)
		}

		source := tgsrc.NewGotdSource(tgClient)
		ingester := ingest.NewIngester(pgStore, source, ingest.Options{
			BatchLimit:    cfg.BatchLimit,
			FloodWaitMax:  cfg.FloodWaitMax,
			RetentionDays: cfg.RetentionDays,
		})

		runCycle := func() {
			results, runErr := ingester.RunAllActive(ctx)
			for _, r := range results {
				log.Printf("ingestion_run=%d status=%s seen=%d inserted=%d revisions=%d deletions=%d metrics=%d warning=%q",
					r.RunID, r.Status, r.MessagesSeen, r.MessagesInserted, r.RevisionsCreated, r.DeletionsMarked, r.MetricsStored, r.Warning)
			}
			if runErr != nil {
				log.Printf("ingestion cycle error: %v", runErr)
			}
			if erased, err := ingester.EnforceRetention(ctx); err != nil {
				log.Printf("retention erasure error: %v", err)
			} else if erased > 0 {
				log.Printf("retention erasure removed %d expired signals (cutoff=%dd)", erased, cfg.RetentionDays)
			}
		}

		runCycle()
		if cfg.RunOnce {
			return nil
		}

		ticker := time.NewTicker(cfg.PollInterval)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return ctx.Err()
			case <-ticker.C:
				runCycle()
			}
		}
	})
	if err != nil && ctx.Err() == nil {
		log.Fatalf("collector stopped with error: %v", err)
	}
}
