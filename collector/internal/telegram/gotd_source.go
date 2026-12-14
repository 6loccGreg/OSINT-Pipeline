package telegram

import (
	"context"
	"encoding/json"
	"fmt"
	"strings"
	"time"

	"github.com/6loccgreg/telegram-intelligence/collector/internal/model"
	"github.com/gotd/td/session"
	"github.com/gotd/td/telegram"
	"github.com/gotd/td/tg"
	"github.com/gotd/td/tgerr"
)

// GotdSource fetches public Telegram channel messages via MTProto (gotd/td).
type GotdSource struct {
	client *telegram.Client
	api    *tg.Client
}

func NewGotdClient(apiID int, apiHash, sessionPath string) (*telegram.Client, error) {
	if apiID <= 0 || strings.TrimSpace(apiHash) == "" {
		return nil, fmt.Errorf("TELEGRAM_API_ID and TELEGRAM_API_HASH are required for MTProto collection")
	}
	return telegram.NewClient(apiID, apiHash, telegram.Options{
		SessionStorage: &session.FileStorage{Path: sessionPath},
	}), nil
}

func NewGotdSource(client *telegram.Client) *GotdSource {
	return &GotdSource{
		client: client,
		api:    client.API(),
	}
}

func (g *GotdSource) FetchSince(ctx context.Context, ch model.SourceChannel, minMessageID int64, limit int) (model.FetchResult, error) {
	if strings.TrimSpace(ch.Username) == "" {
		return model.FetchResult{}, fmt.Errorf("channel id=%d has no username for public resolution", ch.ID)
	}

	resolved, err := g.api.ContactsResolveUsername(ctx, &tg.ContactsResolveUsernameRequest{
		Username: strings.TrimPrefix(ch.Username, "@"),
	})
	if err != nil {
		return model.FetchResult{}, wrapFloodWait(err)
	}

	var inputChannel *tg.InputPeerChannel
	for _, chat := range resolved.Chats {
		if c, ok := chat.(*tg.Channel); ok {
			inputChannel = &tg.InputPeerChannel{
				ChannelID:  c.ID,
				AccessHash: c.AccessHash,
			}
			break
		}
	}
	if inputChannel == nil {
		return model.FetchResult{}, fmt.Errorf("username %q did not resolve to a public Telegram channel", ch.Username)
	}

	history, err := g.api.MessagesGetHistory(ctx, &tg.MessagesGetHistoryRequest{
		Peer:  inputChannel,
		MinID: int(minMessageID),
		Limit: limit,
	})
	if err != nil {
		return model.FetchResult{}, wrapFloodWait(err)
	}

	rawMessages := extractMessages(history)
	now := time.Now().UTC()
	out := model.FetchResult{
		Messages: make([]model.Message, 0, len(rawMessages)),
	}
	for _, m := range rawMessages {
		converted, ok := convertMessage(m, now)
		if ok {
			out.Messages = append(out.Messages, converted)
		}
	}
	return out, nil
}

func extractMessages(res tg.MessagesMessagesClass) []*tg.Message {
	var list []tg.MessageClass
	switch v := res.(type) {
	case *tg.MessagesMessages:
		list = v.Messages
	case *tg.MessagesMessagesSlice:
		list = v.Messages
	case *tg.MessagesChannelMessages:
		list = v.Messages
	}
	msgs := make([]*tg.Message, 0, len(list))
	for _, item := range list {
		if m, ok := item.(*tg.Message); ok {
			msgs = append(msgs, m)
		}
	}
	return msgs
}

func convertMessage(m *tg.Message, capturedAt time.Time) (model.Message, bool) {
	if m == nil {
		return model.Message{}, false
	}
	payload, _ := json.Marshal(m)
	msg := model.Message{
		TelegramMessageID: int64(m.ID),
		MessageDate:       time.Unix(int64(m.Date), 0).UTC(),
		RawText:           m.Message,
		URLs:              extractURLs(m.Entities, m.Message),
		HasMedia:          m.Media != nil,
		RawPayload:        payload,
	}

	if m.EditDate > 0 {
		t := time.Unix(int64(m.EditDate), 0).UTC()
		msg.EditedAt = &t
	}
	if fwd, ok := m.GetFwdFrom(); ok {
		if fwd.FromID != nil {
			if peerCh, ok := fwd.FromID.(*tg.PeerChannel); ok {
				id := peerCh.ChannelID
				msg.ForwardedFromChannelID = &id
			}
		}
		if fwd.ChannelPost > 0 {
			postID := int64(fwd.ChannelPost)
			msg.ForwardedMessageID = &postID
		}
	}
	if reply, ok := m.GetReplyTo(); ok {
		if rh, ok := reply.(*tg.MessageReplyHeader); ok && rh.ReplyToMsgID > 0 {
			replyID := int64(rh.ReplyToMsgID)
			msg.ReplyToMessageID = &replyID
		}
	}

	metrics := buildMetrics(m, capturedAt)
	if metrics != nil {
		msg.Metrics = metrics
	}
	return msg, true
}

func buildMetrics(m *tg.Message, capturedAt time.Time) *model.MetricSnapshot {
	snap := &model.MetricSnapshot{
		CapturedAt: capturedAt,
		Reactions:  map[string]int64{},
	}
	hasAny := false
	if views, ok := m.GetViews(); ok {
		v := int64(views)
		snap.Views = &v
		hasAny = true
	}
	if forwards, ok := m.GetForwards(); ok {
		v := int64(forwards)
		snap.Forwards = &v
		hasAny = true
	}
	if replies, ok := m.GetReplies(); ok {
		v := int64(replies.Replies)
		snap.Replies = &v
		hasAny = true
	}
	if reactions, ok := m.GetReactions(); ok {
		for _, r := range reactions.Results {
			if emoji, ok := r.Reaction.(*tg.ReactionEmoji); ok {
				snap.Reactions[emoji.Emoticon] = int64(r.Count)
				hasAny = true
			}
		}
	}
	if !hasAny {
		return nil
	}
	return snap
}

func extractURLs(entities []tg.MessageEntityClass, text string) []string {
	var urls []string
	seen := map[string]struct{}{}
	runes := []rune(text)
	for _, ent := range entities {
		var u string
		switch e := ent.(type) {
		case *tg.MessageEntityTextURL:
			u = e.URL
		case *tg.MessageEntityURL:
			start := e.Offset
			end := e.Offset + e.Length
			if start >= 0 && end <= len(runes) && start < end {
				u = string(runes[start:end])
			}
		}
		if u != "" {
			if _, ok := seen[u]; !ok {
				seen[u] = struct{}{}
				urls = append(urls, u)
			}
		}
	}
	return urls
}

func wrapFloodWait(err error) error {
	if wait, ok := tgerr.AsFloodWait(err); ok {
		return &model.FloodWaitError{Wait: wait, Err: err}
	}
	return err
}
