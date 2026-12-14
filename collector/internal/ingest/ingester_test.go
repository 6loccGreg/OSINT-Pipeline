package ingest_test

import (
	"context"
	"fmt"
	"strings"
	"testing"
	"time"

	"github.com/6loccgreg/telegram-intelligence/collector/internal/ingest"
	"github.com/6loccgreg/telegram-intelligence/collector/internal/model"
	"github.com/6loccgreg/telegram-intelligence/collector/internal/store"
)

type fakeSignal struct {
	id                int64
	channelID         int64
	telegramMessageID int64
	messageDate       time.Time
	rawText           string
	editedAt          *time.Time
	deletedAt         *time.Time
}

type fakeRevision struct {
	signalID   int64
	revisionNo int
	rawText    string
	editDate   time.Time
}

type fakeRun struct {
	id        int64
	channelID int64
	update    store.RunUpdate
}

type memoryStore struct {
	channels  map[int64]*model.SourceChannel
	signals   map[string]*fakeSignal
	byID      map[int64]*fakeSignal
	revisions []fakeRevision
	metrics   []model.MetricSnapshot
	runs      []*fakeRun
	nextSigID int64
	nextRunID int64
}

func newMemoryStore(channels ...model.SourceChannel) *memoryStore {
	ms := &memoryStore{
		channels: make(map[int64]*model.SourceChannel),
		signals:  make(map[string]*fakeSignal),
		byID:     make(map[int64]*fakeSignal),
	}
	for i := range channels {
		c := channels[i]
		ms.channels[c.ID] = &c
	}
	return ms
}

func sigKey(channelID, msgID int64) string {
	return fmt.Sprintf("%d:%d", channelID, msgID)
}

func (m *memoryStore) ListActiveChannels(_ context.Context) ([]model.SourceChannel, error) {
	out := make([]model.SourceChannel, 0, len(m.channels))
	for _, c := range m.channels {
		out = append(out, *c)
	}
	return out, nil
}

func (m *memoryStore) StartIngestionRun(_ context.Context, sourceChannelID int64) (int64, error) {
	m.nextRunID++
	m.runs = append(m.runs, &fakeRun{
		id:        m.nextRunID,
		channelID: sourceChannelID,
		update:    store.RunUpdate{Status: "RUNNING"},
	})
	return m.nextRunID, nil
}

func (m *memoryStore) FinishIngestionRun(_ context.Context, runID int64, update store.RunUpdate) error {
	for _, r := range m.runs {
		if r.id == runID {
			r.update = update
			return nil
		}
	}
	return fmt.Errorf("run %d not found", runID)
}

func (m *memoryStore) InsertSignalIgnore(_ context.Context, sourceChannelID int64, msg model.Message) (int64, bool, error) {
	key := sigKey(sourceChannelID, msg.TelegramMessageID)
	if existing, ok := m.signals[key]; ok {
		return existing.id, false, nil
	}
	m.nextSigID++
	s := &fakeSignal{
		id:                m.nextSigID,
		channelID:         sourceChannelID,
		telegramMessageID: msg.TelegramMessageID,
		messageDate:       msg.MessageDate,
		rawText:           msg.RawText,
		editedAt:          msg.EditedAt,
	}
	m.signals[key] = s
	m.byID[s.id] = s
	return s.id, true, nil
}

func (m *memoryStore) FindSignal(_ context.Context, sourceChannelID, telegramMessageID int64) (*store.ExistingSignal, error) {
	s, ok := m.signals[sigKey(sourceChannelID, telegramMessageID)]
	if !ok {
		return nil, nil
	}
	return &store.ExistingSignal{
		ID:        s.id,
		RawText:   s.rawText,
		EditedAt:  s.editedAt,
		DeletedAt: s.deletedAt,
	}, nil
}

func (m *memoryStore) RecordEdit(_ context.Context, signalID int64, newText string, editDate time.Time) (bool, error) {
	s, ok := m.byID[signalID]
	if !ok {
		return false, fmt.Errorf("signal %d not found", signalID)
	}
	lastText := s.rawText
	revNo := 0
	for _, r := range m.revisions {
		if r.signalID == signalID {
			lastText = r.rawText
			revNo = r.revisionNo
		}
	}
	if lastText == newText {
		return false, nil
	}
	m.revisions = append(m.revisions, fakeRevision{
		signalID:   signalID,
		revisionNo: revNo + 1,
		rawText:    newText,
		editDate:   editDate,
	})
	t := editDate
	s.editedAt = &t
	return true, nil
}

func (m *memoryStore) MarkDeleted(_ context.Context, signalID int64, deletedAt time.Time) error {
	s, ok := m.byID[signalID]
	if !ok {
		return fmt.Errorf("signal %d not found", signalID)
	}
	if s.deletedAt == nil {
		t := deletedAt
		s.deletedAt = &t
	}
	return nil
}

func (m *memoryStore) InsertMetricSnapshot(_ context.Context, _ int64, snapshot model.MetricSnapshot) error {
	m.metrics = append(m.metrics, snapshot)
	return nil
}

func (m *memoryStore) UpdateChannelCursor(_ context.Context, sourceChannelID, lastMessageID int64) error {
	ch := m.channels[sourceChannelID]
	if ch.LastScrapedMessageID == nil || lastMessageID > *ch.LastScrapedMessageID {
		v := lastMessageID
		ch.LastScrapedMessageID = &v
	}
	return nil
}

func (m *memoryStore) EraseExpiredSignals(_ context.Context, cutoff time.Time) (int64, error) {
	var erased int64
	for key, s := range m.signals {
		if s.messageDate.Before(cutoff) {
			delete(m.signals, key)
			delete(m.byID, s.id)
			erased++
		}
	}
	return erased, nil
}

type fakeSource struct {
	responses []func() (model.FetchResult, error)
	calls     int
}

func (f *fakeSource) FetchSince(_ context.Context, _ model.SourceChannel, _ int64, _ int) (model.FetchResult, error) {
	idx := f.calls
	f.calls++
	if idx >= len(f.responses) {
		return model.FetchResult{}, nil
	}
	return f.responses[idx]()
}

func ptrInt64(v int64) *int64 { return &v }

func TestSlice1cAcceptanceCriteria(t *testing.T) {
	ctx := context.Background()
	now := time.Date(2026, 12, 14, 12, 0, 0, 0, time.UTC)
	channel := model.SourceChannel{ID: 1, TelegramChannelID: -100123456789, Username: "mil_informant"}
	st := newMemoryStore(channel)

	msg1 := model.Message{
		TelegramMessageID: 101,
		MessageDate:       now.Add(-2 * time.Hour),
		RawText:           "Initial report from Kharkiv",
		Metrics: &model.MetricSnapshot{
			CapturedAt: now,
			Views:      ptrInt64(1500),
			Forwards:   ptrInt64(42),
			Replies:    ptrInt64(7),
			Reactions:  map[string]int64{"🔥": 12},
		},
	}
	oldMsg := model.Message{
		TelegramMessageID: 100,
		MessageDate:       now.Add(-95 * 24 * time.Hour), // older than 90d retention
		RawText:           "Old report beyond retention",
	}

	editTime := now.Add(-30 * time.Minute)
	editedMsg1 := msg1
	editedMsg1.RawText = "Corrected report from Kharkiv"
	editedMsg1.EditedAt = &editTime

	var slept []time.Duration
	src := &fakeSource{
		responses: []func() (model.FetchResult, error){
			// Run 1: flood wait 2s then succeeds with 2 messages (AC1, AC4, AC5)
			func() (model.FetchResult, error) {
				return model.FetchResult{}, &model.FloodWaitError{Wait: 2 * time.Second}
			},
			func() (model.FetchResult, error) {
				return model.FetchResult{Messages: []model.Message{oldMsg, msg1}}, nil
			},
			// Run 2: re-run over same range with edit + deletion (AC2, AC3)
			func() (model.FetchResult, error) {
				return model.FetchResult{
					Messages: []model.Message{editedMsg1},
					Deleted:  []int64{101},
				}, nil
			},
		},
	}

	ing := ingest.NewIngester(st, src, ingest.Options{
		BatchLimit:    50,
		FloodWaitMax:  10 * time.Second,
		RetentionDays: 90,
		Sleep: func(_ context.Context, d time.Duration) error {
			slept = append(slept, d)
			return nil
		},
		Now: func() time.Time { return now },
	})

	// Run 1
	res1, err := ing.IngestChannel(ctx, *st.channels[1])
	if err != nil {
		t.Fatalf("run 1 failed: %v", err)
	}
	if res1.Status != "SUCCEEDED" || res1.MessagesInserted != 2 {
		t.Fatalf("unexpected run 1 result: %+v", res1)
	}
	// AC1: cursor advanced to 101 and ingestion_run recorded
	if st.channels[1].LastScrapedMessageID == nil || *st.channels[1].LastScrapedMessageID != 101 {
		t.Fatalf("expected cursor 101, got %v", st.channels[1].LastScrapedMessageID)
	}
	// AC4: metrics stored in signal_metric_snapshot
	if len(st.metrics) != 1 || *st.metrics[0].Views != 1500 || st.metrics[0].Reactions["🔥"] != 12 {
		t.Fatalf("expected 1 metric snapshot with views=1500, got %+v", st.metrics)
	}
	// AC5: flood wait respected and logged in ingestion_run.error without failing run
	if len(slept) != 1 || slept[0] != 2*time.Second {
		t.Fatalf("expected 2s flood-wait sleep, got %v", slept)
	}
	if st.runs[0].update.Error == nil || !strings.Contains(*st.runs[0].update.Error, "flood wait 2s") {
		t.Fatalf("expected flood wait warning in ingestion_run.error, got %v", st.runs[0].update.Error)
	}

	// Run 2: same message ID 101 with edit + deletion
	res2, err := ing.IngestChannel(ctx, *st.channels[1])
	if err != nil {
		t.Fatalf("run 2 failed: %v", err)
	}
	// AC2: zero duplicate signals inserted
	if res2.MessagesInserted != 0 || len(st.signals) != 2 {
		t.Fatalf("expected 0 duplicates and 2 total signals, got inserted=%d total=%d", res2.MessagesInserted, len(st.signals))
	}
	// AC3: revision created, raw_text stayed immutable, edited_at & deleted_at set
	if len(st.revisions) != 1 || st.revisions[0].rawText != "Corrected report from Kharkiv" {
		t.Fatalf("expected 1 revision with corrected text, got %+v", st.revisions)
	}
	sig101 := st.signals[sigKey(1, 101)]
	if sig101.rawText != "Initial report from Kharkiv" {
		t.Fatalf("signal raw_text must remain immutable, got %q", sig101.rawText)
	}
	if sig101.editedAt == nil || sig101.deletedAt == nil {
		t.Fatalf("expected edited_at and deleted_at set on signal 101")
	}

	// AC6: retention erasure removes expired signal (>90d) and keeps recent signal
	erased, err := ing.EnforceRetention(ctx)
	if err != nil {
		t.Fatalf("retention erasure failed: %v", err)
	}
	if erased != 1 || len(st.signals) != 1 || st.signals[sigKey(1, 101)] == nil {
		t.Fatalf("expected 1 expired signal erased and signal 101 retained, got erased=%d remaining=%d", erased, len(st.signals))
	}
}
