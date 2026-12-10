package gobench

import (
	"bufio"
	"os"
	"path/filepath"
	"testing"

	"github.com/rs/zerolog"
)

func logFile(b *testing.B) *os.File {
	file, err := os.Create(filepath.Join(b.TempDir(), "zerolog.log"))
	if err != nil {
		b.Fatal(err)
	}
	b.Cleanup(func() { file.Close() })
	return file
}

func logInParallel(b *testing.B, logger zerolog.Logger) {
	b.ResetTimer()
	b.RunParallel(func(pb *testing.PB) {
		order := int64(10_000_000)
		for pb.Next() {
			logger.Info().Int64("order", order).Str("user", "alice").Msg("order placed")
			order++
		}
	})
}

func BenchmarkZerologBufferedInfoToAFile(b *testing.B) {
	zerolog.TimeFieldFormat = zerolog.TimeFormatUnixMs
	buffer := bufio.NewWriterSize(logFile(b), 64<<10)
	logInParallel(b, zerolog.New(zerolog.SyncWriter(buffer)).With().Timestamp().Logger())
	if err := buffer.Flush(); err != nil {
		b.Fatal(err)
	}
}

func BenchmarkZerologDefaultInfoToAFile(b *testing.B) {
	zerolog.TimeFieldFormat = "2006-01-02T15:04:05Z07:00"
	logInParallel(b, zerolog.New(logFile(b)).With().Timestamp().Logger())
}
