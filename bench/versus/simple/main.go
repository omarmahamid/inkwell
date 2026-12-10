package main

import (
	"bufio"
	"os"
	"strconv"
	"sync"

	"github.com/rs/zerolog"
)

func main() {
	threads, _ := strconv.Atoi(os.Args[1])
	total, _ := strconv.ParseInt(os.Args[2], 10, 64)
	linesPerThread := total / int64(threads)
	out := os.Stdout
	if os.Args[3] != "-" {
		file, err := os.Create(os.Args[3])
		if err != nil {
			panic(err)
		}
		out = file
	}
	unbuffered := len(os.Args) > 4 && os.Args[4] == "unbuffered"
	buffer := bufio.NewWriterSize(out, 64<<10)
	zerolog.TimeFieldFormat = zerolog.TimeFormatUnixMs
	logger := zerolog.New(zerolog.SyncWriter(buffer)).With().Timestamp().Logger()
	if unbuffered {
		logger = zerolog.New(out).With().Timestamp().Logger()
	}

	var workers sync.WaitGroup
	for t := 0; t < threads; t++ {
		workers.Add(1)
		go func() {
			defer workers.Done()
			for i := int64(0); i < linesPerThread; i++ {
				logger.Info().Int64("order", i).Str("user", "alice").Msg("order placed")
			}
		}()
	}
	workers.Wait()
	if err := buffer.Flush(); err != nil {
		panic(err)
	}
}
