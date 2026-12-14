package ingest

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"time"

	"github.com/6loccgreg/telegram-intelligence/collector/internal/model"
	"github.com/6loccgreg/telegram-intelligence/collector/internal/store"
)

type TelegramSource interface {
	FetchSince(ctx context.Context, channel model.SourceChannel, minMessageID int64, limit int) (model.FetchResult, error)
}

type SleepFunc func(ctx context.Context, d time.Duration) error

type Options struct {
	BatchLimit    int
	FloodWaitMax  time.Duration
	RetentionDays int
	Sleep         SleepFunc
	Now           func() time.Time
}

type ChannelRunResult struct {
	RunID            int64
	Status           string
	MessagesSeen     int
	MessagesInserted int
	RevisionsCreated int
	DeletionsMarked  int
	MetricsStored    int
	LastMessageID    *int64
	Warning          string
}

type Ingester struct {
	store  store.Store
	source TelegramSource
	opts   Options
}

func NewIngester(st store.Store, src TelegramSource, opts Options) *Ingester {
	if opts.BatchLimit <= 0 {
		opts.BatchLimit = 100
	}
	if opts.FloodWaitMax <= 0 {
		opts.FloodWaitMax = 60 * time.Second
	}
	if opts.RetentionDays <= 0 {
		opts.RetentionDays = 90
	}
	if opts.Sleep == nil {
		opts.Sleep = defaultSleep
	}
	if opts.Now == nil {
		opts.Now = func() time.Time { return time.Now().UTC() }
	}
	return &Ingester{store: st, source: src, opts: opts}
}

func (in *Ingester) RunAllActive(ctx context.Context) ([]ChannelRunResult, error) {
	channels, err := in.store.ListActiveChannels(ctx)
	if err != nil {
		return nil, err
	}
	results := make([]ChannelRunResult, 0, len(channels))
	for _, ch := range channels {
		res, err := in.IngestChannel(ctx, ch)
		results = append(results, res)
		if err != nil {
			return results, err
		}
	}
	return results, nil
}

func (in *Ingester) IngestChannel(ctx context.Context, ch model.SourceChannel) (ChannelRunResult, error) {
	runID, err := in.store.StartIngestionRun(ctx, ch.ID)
	if err != nil {
		return ChannelRunResult{}, err
	}

	var minID int64
	if ch.LastScrapedMessageID != nil {
		minID = *ch.LastScrapedMessageID
	}

	var warnings []string
	var fetchRes model.FetchResult
	fetchRes, err = in.fetchWithFloodWait(ctx, ch, minID, &warnings)
	if err != nil {
		var fw *model.FloodWaitError
		if errors.As(err, &fw) {
			msg := fmt.Sprintf("flood wait exceeded cap (%s > %s): %v", fw.Wait, in.opts.FloodWaitMax, fw)
			warnings = append(warnings, msg)
			warnStr := strings.Join(warnings, "; ")
			_ = in.store.FinishIngestionRun(ctx, runID, store.RunUpdate{
				Status: "SUCCEEDED",
				Error:  &warnStr,
			})
			return ChannelRunResult{
				RunID:   runID,
				Status:  "SUCCEEDED",
				Warning: warnStr,
			}, nil
		}

		errStr := err.Error()
		_ = in.store.FinishIngestionRun(ctx, runID, store.RunUpdate{
			Status: "FAILED",
			Error:  &errStr,
		})
		return ChannelRunResult{RunID: runID, Status: "FAILED", Warning: errStr}, err
	}

	result := ChannelRunResult{
		RunID:        runID,
		Status:       "SUCCEEDED",
		MessagesSeen: len(fetchRes.Messages),
	}

	var firstID, lastID *int64
	for _, msg := range fetchRes.Messages {
		if firstID == nil || msg.TelegramMessageID < *firstID {
			v := msg.TelegramMessageID
			firstID = &v
		}
		if lastID == nil || msg.TelegramMessageID > *lastID {
			v := msg.TelegramMessageID
			lastID = &v
		}

		signalID, inserted, err := in.store.InsertSignalIgnore(ctx, ch.ID, msg)
		if err != nil {
			errStr := err.Error()
			_ = in.store.FinishIngestionRun(ctx, runID, store.RunUpdate{
				Status:           "FAILED",
				FirstMessageID:   firstID,
				LastMessageID:    lastID,
				MessagesSeen:     result.MessagesSeen,
				MessagesInserted: result.MessagesInserted,
				Error:            &errStr,
			})
			return result, err
		}

		if inserted {
			result.MessagesInserted++
		} else if msg.EditedAt != nil {
			recorded, err := in.store.RecordEdit(ctx, signalID, msg.RawText, *msg.EditedAt)
			if err != nil {
				return in.failRun(ctx, runID, firstID, lastID, result, err)
			}
			if recorded {
				result.RevisionsCreated++
			}
		}

		if msg.Deleted {
			if err := in.store.MarkDeleted(ctx, signalID, in.opts.Now()); err != nil {
				return in.failRun(ctx, runID, firstID, lastID, result, err)
			}
			result.DeletionsMarked++
		}

		if msg.Metrics != nil {
			if err := in.store.InsertMetricSnapshot(ctx, signalID, *msg.Metrics); err != nil {
				return in.failRun(ctx, runID, firstID, lastID, result, err)
			}
			result.MetricsStored++
		}
	}

	for _, deletedMsgID := range fetchRes.Deleted {
		existing, err := in.store.FindSignal(ctx, ch.ID, deletedMsgID)
		if err != nil {
			return in.failRun(ctx, runID, firstID, lastID, result, err)
		}
		if existing != nil {
			if err := in.store.MarkDeleted(ctx, existing.ID, in.opts.Now()); err != nil {
				return in.failRun(ctx, runID, firstID, lastID, result, err)
			}
			result.DeletionsMarked++
		}
	}

	if lastID != nil {
		if err := in.store.UpdateChannelCursor(ctx, ch.ID, *lastID); err != nil {
			return in.failRun(ctx, runID, firstID, lastID, result, err)
		}
		result.LastMessageID = lastID
	}

	var warnPtr *string
	if len(warnings) > 0 {
		joined := strings.Join(warnings, "; ")
		warnPtr = &joined
		result.Warning = joined
	}

	if err := in.store.FinishIngestionRun(ctx, runID, store.RunUpdate{
		Status:           "SUCCEEDED",
		FirstMessageID:   firstID,
		LastMessageID:    lastID,
		MessagesSeen:     result.MessagesSeen,
		MessagesInserted: result.MessagesInserted,
		Error:            warnPtr,
	}); err != nil {
		return result, err
	}
	return result, nil
}

func (in *Ingester) EnforceRetention(ctx context.Context) (int64, error) {
	cutoff := in.opts.Now().Add(-time.Duration(in.opts.RetentionDays) * 24 * time.Hour)
	return in.store.EraseExpiredSignals(ctx, cutoff)
}

func (in *Ingester) fetchWithFloodWait(
	ctx context.Context,
	ch model.SourceChannel,
	minID int64,
	warnings *[]string,
) (model.FetchResult, error) {
	for attempt := 0; attempt < 2; attempt++ {
		res, err := in.source.FetchSince(ctx, ch, minID, in.opts.BatchLimit)
		if err == nil {
			return res, nil
		}
		var fw *model.FloodWaitError
		if !errors.As(err, &fw) {
			return model.FetchResult{}, err
		}
		if fw.Wait > in.opts.FloodWaitMax {
			return model.FetchResult{}, fw
		}
		*warnings = append(*warnings, fmt.Sprintf("flood wait %s respected on channel %d", fw.Wait, ch.ID))
		if sleepErr := in.opts.Sleep(ctx, fw.Wait); sleepErr != nil {
			return model.FetchResult{}, sleepErr
		}
	}
	return in.source.FetchSince(ctx, ch, minID, in.opts.BatchLimit)
}

func (in *Ingester) failRun(
	ctx context.Context,
	runID int64,
	firstID, lastID *int64,
	result ChannelRunResult,
	err error,
) (ChannelRunResult, error) {
	errStr := err.Error()
	result.Status = "FAILED"
	result.Warning = errStr
	_ = in.store.FinishIngestionRun(ctx, runID, store.RunUpdate{
		Status:           "FAILED",
		FirstMessageID:   firstID,
		LastMessageID:    lastID,
		MessagesSeen:     result.MessagesSeen,
		MessagesInserted: result.MessagesInserted,
		Error:            &errStr,
	})
	return result, err
}

func defaultSleep(ctx context.Context, d time.Duration) error {
	timer := time.NewTimer(d)
	defer timer.Stop()
	select {
	case <-ctx.Done():
		return ctx.Err()
	case <-timer.C:
		return nil
	}
}
