#ifndef THAIBRIDGE_CAPTURE_BRIDGE_H
#define THAIBRIDGE_CAPTURE_BRIDGE_H
#include <stdbool.h>
#include <stdint.h>

typedef struct TBCapture TBCapture;
enum { TB_ACCEPTED = 0, TB_BACKPRESSURE = 1, TB_UNAVAILABLE = 2, TB_INVALID = 3 };

/* Opens an asynchronous worker. Use an immutable, app-private model pack.
   Wait for ready before starting capture. Poll serialized UTF-8 events from
   one consumer and free each string. Audio is copied during offer/stop.
   A backpressure rejection records a missing frame in the capture clock.
   Use one capture producer, serialize close against all calls, and close
   away from capture/UI threads: it joins the model loader or inference worker. */
TBCapture *tb_capture_open(const char *path, uint64_t start, uint32_t capacity, bool quiet);
/* Opens with an explicit model look-ahead (480 or 960 ms; 0 keeps the pack default). */
TBCapture *tb_capture_open_mode(const char *path, uint64_t start, uint32_t capacity, bool quiet, uint32_t lookahead_ms);
int32_t tb_capture_offer(const TBCapture *, uint64_t start, const int16_t *pcm, uint32_t count);
/* Callback mode accepts 1–16000 samples. Use ingest/finish_input together
   instead of offer/stop. A discontinuity discards any previous partial frame
   and reports its span as part of the gap. Fence discards buffered audio. */
int32_t tb_capture_ingest(const TBCapture *, uint64_t start, const int16_t *pcm, uint32_t count);
int32_t tb_capture_finish_input(const TBCapture *);
int32_t tb_capture_fence(const TBCapture *, bool reset, uint64_t sample);
int32_t tb_capture_stop(const TBCapture *, uint64_t end, const int16_t *tail, uint32_t count);
char *tb_capture_poll(const TBCapture *);
void tb_capture_free(char *);
void tb_capture_close(TBCapture *);
#endif
