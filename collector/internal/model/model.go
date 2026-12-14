package model

import (
	"fmt"
	"time"
)

type SourceChannel struct {
	ID                   int64
	TelegramChannelID    int64
	Username             string
	Title                string
	LastScrapedMessageID *int64
}

type MetricSnapshot struct {
	CapturedAt time.Time
	Views      *int64
	Forwards   *int64
	Replies    *int64
	Reactions  map[string]int64
}

type Message struct {
	TelegramMessageID      int64
	MessageDate            time.Time
	RawText                string
	Language               *string
	ForwardedFromChannelID *int64
	ForwardedMessageID     *int64
	ReplyToMessageID       *int64
	URLs                   []string
	HasMedia               bool
	RawPayload             []byte
	EditedAt               *time.Time
	Deleted                bool
	Metrics                *MetricSnapshot
}

type FetchResult struct {
	Messages []Message
	Deleted  []int64
}

type FloodWaitError struct {
	Wait time.Duration
	Err  error
}

func (e *FloodWaitError) Error() string {
	if e.Err != nil {
		return fmt.Sprintf("telegram flood wait %s: %v", e.Wait, e.Err)
	}
	return fmt.Sprintf("telegram flood wait %s", e.Wait)
}

func (e *FloodWaitError) Unwrap() error {
	return e.Err
}
