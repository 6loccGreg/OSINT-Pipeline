package store

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"

	"github.com/6loccgreg/telegram-intelligence/collector/internal/model"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

type ExistingSignal struct {
	ID        int64
	RawText   string
	EditedAt  *time.Time
	DeletedAt *time.Time
}

type RunUpdate struct {
	Status           string
	FirstMessageID   *int64
	LastMessageID    *int64
	MessagesSeen     int
	MessagesInserted int
	Error            *string
}

type Store interface {
	ListActiveChannels(ctx context.Context) ([]model.SourceChannel, error)
	StartIngestionRun(ctx context.Context, sourceChannelID int64) (int64, error)
	FinishIngestionRun(ctx context.Context, runID int64, update RunUpdate) error
	InsertSignalIgnore(ctx context.Context, sourceChannelID int64, msg model.Message) (signalID int64, inserted bool, err error)
	FindSignal(ctx context.Context, sourceChannelID int64, telegramMessageID int64) (*ExistingSignal, error)
	RecordEdit(ctx context.Context, signalID int64, newText string, editDate time.Time) (bool, error)
	MarkDeleted(ctx context.Context, signalID int64, deletedAt time.Time) error
	InsertMetricSnapshot(ctx context.Context, signalID int64, snapshot model.MetricSnapshot) error
	UpdateChannelCursor(ctx context.Context, sourceChannelID int64, lastMessageID int64) error
	EraseExpiredSignals(ctx context.Context, cutoff time.Time) (int64, error)
}

type PostgresStore struct {
	pool *pgxpool.Pool
}

func NewPostgresStore(pool *pgxpool.Pool) *PostgresStore {
	return &PostgresStore{pool: pool}
}

func (s *PostgresStore) ListActiveChannels(ctx context.Context) ([]model.SourceChannel, error) {
	rows, err := s.pool.Query(ctx, `
		SELECT id, telegram_channel_id, COALESCE(username, ''), COALESCE(title, ''), last_scraped_message_id
		FROM source_channel
		WHERE active = true
		ORDER BY id ASC
	`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var channels []model.SourceChannel
	for rows.Next() {
		var ch model.SourceChannel
		if err := rows.Scan(&ch.ID, &ch.TelegramChannelID, &ch.Username, &ch.Title, &ch.LastScrapedMessageID); err != nil {
			return nil, err
		}
		channels = append(channels, ch)
	}
	return channels, rows.Err()
}

func (s *PostgresStore) StartIngestionRun(ctx context.Context, sourceChannelID int64) (int64, error) {
	var runID int64
	err := s.pool.QueryRow(ctx, `
		INSERT INTO ingestion_run (source_channel_id, status)
		VALUES ($1, 'RUNNING')
		RETURNING id
	`, sourceChannelID).Scan(&runID)
	return runID, err
}

func (s *PostgresStore) FinishIngestionRun(ctx context.Context, runID int64, update RunUpdate) error {
	_, err := s.pool.Exec(ctx, `
		UPDATE ingestion_run
		SET finished_at = now(),
		    status = $2,
		    first_message_id = $3,
		    last_message_id = $4,
		    messages_seen = $5,
		    messages_inserted = $6,
		    error = $7
		WHERE id = $1
	`, runID, update.Status, update.FirstMessageID, update.LastMessageID,
		update.MessagesSeen, update.MessagesInserted, update.Error)
	return err
}

func (s *PostgresStore) InsertSignalIgnore(ctx context.Context, sourceChannelID int64, msg model.Message) (int64, bool, error) {
	urls := msg.URLs
	if urls == nil {
		urls = []string{}
	}
	var rawPayload *string
	if len(msg.RawPayload) > 0 {
		str := string(msg.RawPayload)
		rawPayload = &str
	}
	var deletedAt *time.Time
	if msg.Deleted {
		now := time.Now().UTC()
		deletedAt = &now
	}

	var id int64
	err := s.pool.QueryRow(ctx, `
		INSERT INTO signal (
			source_channel_id, telegram_message_id, message_date, raw_text, language,
			content_hash, forwarded_from_channel_id, forwarded_message_id, reply_to_message_id,
			urls, has_media, raw_payload, edited_at, deleted_at, status
		)
		VALUES (
			$1, $2, $3, $4, $5,
			$6, $7, $8, $9,
			$10, $11, $12::jsonb, $13, $14, 'NEW'
		)
		ON CONFLICT (source_channel_id, telegram_message_id) DO NOTHING
		RETURNING id
	`,
		sourceChannelID,
		msg.TelegramMessageID,
		msg.MessageDate.UTC(),
		msg.RawText,
		msg.Language,
		ContentHash(msg.RawText),
		msg.ForwardedFromChannelID,
		msg.ForwardedMessageID,
		msg.ReplyToMessageID,
		urls,
		msg.HasMedia,
		rawPayload,
		msg.EditedAt,
		deletedAt,
	).Scan(&id)
	if err == nil {
		return id, true, nil
	}
	if !errors.Is(err, pgx.ErrNoRows) {
		return 0, false, err
	}

	existing, err := s.FindSignal(ctx, sourceChannelID, msg.TelegramMessageID)
	if err != nil {
		return 0, false, err
	}
	if existing == nil {
		return 0, false, fmt.Errorf("signal conflict occurred but row not found for channel=%d msg=%d", sourceChannelID, msg.TelegramMessageID)
	}
	return existing.ID, false, nil
}

func (s *PostgresStore) FindSignal(ctx context.Context, sourceChannelID int64, telegramMessageID int64) (*ExistingSignal, error) {
	var sig ExistingSignal
	err := s.pool.QueryRow(ctx, `
		SELECT id, raw_text, edited_at, deleted_at
		FROM signal
		WHERE source_channel_id = $1 AND telegram_message_id = $2
	`, sourceChannelID, telegramMessageID).Scan(&sig.ID, &sig.RawText, &sig.EditedAt, &sig.DeletedAt)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	return &sig, nil
}

func (s *PostgresStore) RecordEdit(ctx context.Context, signalID int64, newText string, editDate time.Time) (bool, error) {
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return false, err
	}
	defer tx.Rollback(ctx)

	var lastText string
	var nextRev int
	err = tx.QueryRow(ctx, `
		SELECT COALESCE((
			SELECT raw_text FROM signal_revision WHERE signal_id = $1 ORDER BY revision_no DESC LIMIT 1
		), (
			SELECT raw_text FROM signal WHERE id = $1
		)),
		COALESCE((SELECT MAX(revision_no) FROM signal_revision WHERE signal_id = $1), 0) + 1
	`, signalID).Scan(&lastText, &nextRev)
	if err != nil {
		return false, err
	}
	if lastText == newText {
		return false, nil
	}

	_, err = tx.Exec(ctx, `
		INSERT INTO signal_revision (signal_id, revision_no, raw_text, edit_date)
		VALUES ($1, $2, $3, $4)
	`, signalID, nextRev, newText, editDate.UTC())
	if err != nil {
		return false, err
	}

	_, err = tx.Exec(ctx, `
		UPDATE signal
		SET edited_at = $2
		WHERE id = $1
	`, signalID, editDate.UTC())
	if err != nil {
		return false, err
	}

	if err := tx.Commit(ctx); err != nil {
		return false, err
	}
	return true, nil
}

func (s *PostgresStore) MarkDeleted(ctx context.Context, signalID int64, deletedAt time.Time) error {
	_, err := s.pool.Exec(ctx, `
		UPDATE signal
		SET deleted_at = COALESCE(deleted_at, $2)
		WHERE id = $1
	`, signalID, deletedAt.UTC())
	return err
}

func (s *PostgresStore) InsertMetricSnapshot(ctx context.Context, signalID int64, snapshot model.MetricSnapshot) error {
	reactions := snapshot.Reactions
	if reactions == nil {
		reactions = map[string]int64{}
	}
	reactionsJSON, err := json.Marshal(reactions)
	if err != nil {
		return err
	}
	capturedAt := snapshot.CapturedAt.UTC()
	if capturedAt.IsZero() {
		capturedAt = time.Now().UTC()
	}
	_, err = s.pool.Exec(ctx, `
		INSERT INTO signal_metric_snapshot (signal_id, captured_at, views, forwards, replies, reactions)
		VALUES ($1, $2, $3, $4, $5, $6::jsonb)
		ON CONFLICT (signal_id, captured_at) DO NOTHING
	`, signalID, capturedAt, snapshot.Views, snapshot.Forwards, snapshot.Replies, string(reactionsJSON))
	return err
}

func (s *PostgresStore) UpdateChannelCursor(ctx context.Context, sourceChannelID int64, lastMessageID int64) error {
	_, err := s.pool.Exec(ctx, `
		UPDATE source_channel
		SET last_scraped_message_id = GREATEST(COALESCE(last_scraped_message_id, 0), $2),
		    updated_at = now()
		WHERE id = $1
	`, sourceChannelID, lastMessageID)
	return err
}

// EraseExpiredSignals performs an audited GDPR retention erasure using SET LOCAL app.allow_erasure = 'on'.
func (s *PostgresStore) EraseExpiredSignals(ctx context.Context, cutoff time.Time) (int64, error) {
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return 0, err
	}
	defer tx.Rollback(ctx)

	if _, err := tx.Exec(ctx, "SET LOCAL app.allow_erasure = 'on'"); err != nil {
		return 0, err
	}

	expiredCTE := `SELECT id FROM signal WHERE message_date < $1`
	cleanupStatements := []string{
		`DELETE FROM alert WHERE signal_id IN (` + expiredCTE + `)`,
		`DELETE FROM claim_evidence WHERE signal_id IN (` + expiredCTE + `)`,
		`DELETE FROM event_signal WHERE signal_id IN (` + expiredCTE + `)`,
		`DELETE FROM signal_embedding WHERE signal_id IN (` + expiredCTE + `)`,
		`DELETE FROM unresolved_mention WHERE signal_id IN (` + expiredCTE + `)`,
		`DELETE FROM signal_location WHERE signal_id IN (` + expiredCTE + `)`,
		`DELETE FROM signal_entity WHERE signal_id IN (` + expiredCTE + `)`,
		`UPDATE signal SET current_run_id = NULL WHERE id IN (` + expiredCTE + `)`,
		`DELETE FROM llm_analysis_run WHERE signal_id IN (` + expiredCTE + `)`,
		`DELETE FROM signal_revision WHERE signal_id IN (` + expiredCTE + `)`,
		`DELETE FROM signal_translation WHERE signal_id IN (` + expiredCTE + `)`,
		`DELETE FROM signal_metric_snapshot WHERE signal_id IN (` + expiredCTE + `)`,
	}
	for _, stmt := range cleanupStatements {
		if _, err := tx.Exec(ctx, stmt, cutoff.UTC()); err != nil {
			return 0, err
		}
	}

	tag, err := tx.Exec(ctx, `DELETE FROM signal WHERE message_date < $1`, cutoff.UTC())
	if err != nil {
		return 0, err
	}
	if err := tx.Commit(ctx); err != nil {
		return 0, err
	}
	return tag.RowsAffected(), nil
}

func ContentHash(rawText string) string {
	normalized := strings.ToLower(strings.Join(strings.Fields(rawText), " "))
	sum := sha256.Sum256([]byte(normalized))
	return hex.EncodeToString(sum[:])
}
