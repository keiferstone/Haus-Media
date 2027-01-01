package main

import (
	"context"
	"fmt"
	"path/filepath"
	"sync"
)

const defaultFrameMillis = 60_000

func frameSeek(ms int64) string {
	if ms%1000 == 0 {
		return fmt.Sprint(ms / 1000)
	}
	return fmt.Sprintf("%d.%03d", ms/1000, ms%1000)
}

type preview struct {
	source   string
	position int64
	jpeg     []byte
}

// Render only when requested, with one FFmpeg process for previews at a time.
// Keep at most one JPEG per recent title, separate from permanent artwork.
type frameCache struct {
	mu   sync.Mutex
	byID map[string]preview
}

func (c *frameCache) get(index, request context.Context, item Item, extract func(context.Context, string, string) []byte) []byte {
	c.mu.Lock()
	defer c.mu.Unlock()
	if request.Err() != nil || index.Err() != nil {
		return nil
	}
	if p, ok := c.byID[item.ID]; ok && p.source == item.frameSource && p.position == item.FramePosition {
		return p.jpeg
	}
	if actual, err := filepath.EvalSymlinks(item.path); err != nil || actual != item.path {
		return nil
	}
	ctx, cancel := context.WithCancel(request)
	defer cancel()
	stop := context.AfterFunc(index, cancel)
	defer stop()
	data := extract(ctx, item.path, frameSeek(item.FramePosition))
	if len(data) == 0 || ctx.Err() != nil {
		return nil
	}
	if c.byID == nil {
		c.byID = make(map[string]preview)
	}
	if _, ok := c.byID[item.ID]; !ok && len(c.byID) >= 32 {
		for id := range c.byID {
			delete(c.byID, id)
			break
		}
	}
	c.byID[item.ID] = preview{item.frameSource, item.FramePosition, data}
	return data
}
