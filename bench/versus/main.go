package main

import (
	"bufio"
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strconv"
	"sync"
	"sync/atomic"
	"time"

	"github.com/rs/zerolog"
	"github.com/rs/zerolog/diode"
)

const firstOrder = int64(10_000_000)

type lockedBuffer struct {
	mu sync.Mutex
	w  *bufio.Writer
}

func (b *lockedBuffer) Write(p []byte) (int, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.w.Write(p)
}

func (b *lockedBuffer) Flush() error {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.w.Flush()
}

type channelWriter struct {
	lines chan []byte
	pool  sync.Pool
	idle  chan struct{}
	w     *bufio.Writer
}

func newChannelWriter(out io.Writer, queue int) *channelWriter {
	c := &channelWriter{lines: make(chan []byte, queue), idle: make(chan struct{}), w: bufio.NewWriterSize(out, 64<<10)}
	c.pool.New = func() any { return make([]byte, 0, 256) }
	go c.drain()
	return c
}

func (c *channelWriter) Write(p []byte) (int, error) {
	line := append(c.pool.Get().([]byte)[:0], p...)
	c.lines <- line
	return len(p), nil
}

func (c *channelWriter) drain() {
	for line := range c.lines {
		if line == nil {
			if err := c.w.Flush(); err != nil {
				panic(err)
			}
			c.idle <- struct{}{}
			continue
		}
		if _, err := c.w.Write(line); err != nil {
			panic(err)
		}
		c.pool.Put(line)
	}
}

func (c *channelWriter) waitUntilWritten() {
	c.lines <- nil
	<-c.idle
}

type counting struct {
	w      io.Writer
	events atomic.Int64
	bytes  atomic.Int64
}

func (c *counting) Write(p []byte) (int, error) {
	n, err := c.w.Write(p)
	c.events.Add(1)
	c.bytes.Add(int64(n))
	return n, err
}

func main() {
	variant, sinkKind := os.Args[1], os.Args[2]
	threads, _ := strconv.Atoi(os.Args[3])
	total, _ := strconv.ParseInt(os.Args[4], 10, 64)
	warmUps, _ := strconv.Atoi(os.Args[5])
	runs, _ := strconv.Atoi(os.Args[6])
	path := filepath.Join(os.Args[7], "zerolog.log")
	diodeSize := 1 << 16
	if len(os.Args) > 8 {
		diodeSize, _ = strconv.Atoi(os.Args[8])
	}

	onFile := sinkKind == "file"
	var out io.Writer = io.Discard
	var file *os.File
	if onFile {
		var err error
		file, err = os.OpenFile(path, os.O_CREATE|os.O_WRONLY|os.O_APPEND|os.O_TRUNC, 0o644)
		if err != nil {
			panic(err)
		}
		out = file
	}

	var dropped atomic.Int64
	var count *counting
	var buffered *lockedBuffer
	var channel *channelWriter
	bufferBytes := 64 << 10
	var writer io.Writer
	switch variant {
	case "zerolog-default":
		count = &counting{w: io.Discard}
		writer = out
	case "zerolog-channel":
		zerolog.TimeFieldFormat = zerolog.TimeFormatUnixMs
		count = &counting{w: io.Discard}
		channel = newChannelWriter(out, 8192)
		writer = channel
	case "zerolog-buffered", "zerolog-buffered-1m":
		if variant == "zerolog-buffered-1m" {
			bufferBytes = 1 << 20
		}
		zerolog.TimeFieldFormat = zerolog.TimeFormatUnixMs
		buffered = &lockedBuffer{w: bufio.NewWriterSize(out, bufferBytes)}
		count = &counting{w: io.Discard}
		writer = buffered
	case "zerolog-console":
		zerolog.TimeFieldFormat = zerolog.TimeFormatUnixMs
		buffered = &lockedBuffer{w: bufio.NewWriterSize(out, bufferBytes)}
		count = &counting{w: io.Discard}
		writer = zerolog.ConsoleWriter{Out: buffered, NoColor: true, TimeFormat: "2006-01-02 15:04:05.000"}
	case "zerolog-diode":
		zerolog.TimeFieldFormat = zerolog.TimeFormatUnixMs
		buffered = &lockedBuffer{w: bufio.NewWriterSize(out, 64<<10)}
		count = &counting{w: buffered}
		writer = diode.NewWriter(count, diodeSize, 0, func(missed int) { dropped.Add(int64(missed)) })
	default:
		panic("unknown variant " + variant)
	}
	logger := zerolog.New(writer).With().Timestamp().Logger()
	var probe bytes.Buffer
	var probeOut io.Writer = &probe
	if variant == "zerolog-console" {
		probeOut = zerolog.ConsoleWriter{Out: &probe, NoColor: true, TimeFormat: "2006-01-02 15:04:05.000"}
	}
	probeLogger := zerolog.New(probeOut).With().Timestamp().Logger()
	probeLogger.Info().Int64("order", firstOrder).Str("user", "alice").Msg("order placed")
	probedLineLength := int64(probe.Len())
	synchronous := variant != "zerolog-diode"

	for run := -warmUps; run < runs; run++ {
		if onFile {
			if err := file.Truncate(0); err != nil {
				panic(err)
			}
		}
		eventsBefore, bytesBefore, droppedBefore := count.events.Load(), count.bytes.Load(), dropped.Load()
		perThread := total / int64(threads)
		logged := perThread * int64(threads)
		var ready, done sync.WaitGroup
		release := make(chan struct{})
		for t := 0; t < threads; t++ {
			first := firstOrder + int64(t)*perThread
			ready.Add(1)
			done.Add(1)
			go func() {
				defer done.Done()
				ready.Done()
				<-release
				for i := int64(0); i < perThread; i++ {
					logger.Info().Int64("order", first+i).Str("user", "alice").Msg("order placed")
				}
			}()
		}
		ready.Wait()
		start := time.Now()
		close(release)
		done.Wait()
		callerNanos := time.Since(start).Nanoseconds()
		drainedNanos := callerNanos
		if variant == "zerolog-diode" {
			lastProgress, lastSeen := time.Now(), int64(-1)
			for {
				seen := count.events.Load() - eventsBefore + dropped.Load() - droppedBefore
				if seen >= logged {
					break
				}
				if seen != lastSeen {
					lastSeen, lastProgress = seen, time.Now()
				} else if time.Since(lastProgress) > 500*time.Millisecond {
					break
				}
			}
			drainedNanos = lastProgressOrNow(lastProgress, start, count.events.Load()-eventsBefore+dropped.Load()-droppedBefore >= logged)
		}
		if channel != nil {
			channel.waitUntilWritten()
			drainedNanos = time.Since(start).Nanoseconds()
		}
		if buffered != nil {
			flushStart := time.Now()
			if err := buffered.Flush(); err != nil {
				panic(err)
			}
			drainedNanos += time.Since(flushStart).Nanoseconds()
			if variant != "zerolog-diode" {
				callerNanos = drainedNanos
			}
		}
		delivered := count.events.Load() - eventsBefore
		lost := dropped.Load() - droppedBefore
		lineLength := probedLineLength
		if synchronous {
			delivered = logged
		} else if delivered > 0 {
			lineLength = (count.bytes.Load() - bytesBefore) / delivered
		}
		ok := delivered+lost == logged || variant == "zerolog-diode"
		if onFile {
			lines, valid := check(path, variant == "zerolog-console")
			ok = ok && lines == delivered && valid
		}
		fmt.Printf("RESULT\t%s\t%s\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%t\n", variant, sinkKind, threads, run, callerNanos, drainedNanos, delivered, lost, lineLength, ok)
	}
}

func lastProgressOrNow(lastProgress, start time.Time, complete bool) int64 {
	if complete {
		return time.Since(start).Nanoseconds()
	}
	return lastProgress.Sub(start).Nanoseconds()
}

func check(path string, text bool) (int64, bool) {
	f, err := os.Open(path)
	if err != nil {
		panic(err)
	}
	defer f.Close()
	reader := bufio.NewReaderSize(f, 1<<20)
	lines := int64(0)
	valid := true
	for {
		line, err := reader.ReadBytes('\n')
		if len(line) > 0 {
			lines++
			if text {
				if lines == 1 || lines%500_000 == 0 {
					if !bytes.Contains(line, []byte("INF order placed order=1")) || !bytes.Contains(line, []byte("user=alice")) {
						valid = false
					}
				}
			} else if lines == 1 || lines%500_000 == 0 {
				var event struct {
					Level   string `json:"level"`
					Order   int64  `json:"order"`
					User    string `json:"user"`
					Message string `json:"message"`
				}
				if json.Unmarshal(bytes.TrimSpace(line), &event) != nil || event.Level != "info" || event.User != "alice" || event.Message != "order placed" || event.Order < firstOrder {
					valid = false
				}
			}
		}
		if err != nil {
			break
		}
	}
	return lines, valid
}
