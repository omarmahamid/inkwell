package gobench

import (
	"io"
	"testing"

	"github.com/rs/zerolog"
)

func BenchmarkZerologInfoToNothing(b *testing.B) {
	zerolog.TimeFieldFormat = zerolog.TimeFormatUnixMs
	logInParallel(b, zerolog.New(io.Discard).With().Timestamp().Logger())
}

func BenchmarkZerologDebugBelowTheLevel(b *testing.B) {
	zerolog.TimeFieldFormat = zerolog.TimeFormatUnixMs
	logger := zerolog.New(io.Discard).Level(zerolog.InfoLevel).With().Timestamp().Logger()
	b.ResetTimer()
	b.RunParallel(func(pb *testing.PB) {
		order := int64(10_000_000)
		for pb.Next() {
			logger.Debug().Int64("order", order).Str("user", "alice").Msg("order placed")
			order++
		}
	})
}
