#ifndef THAIBRIDGE_VAD_H
#define THAIBRIDGE_VAD_H

#include <stdint.h>

enum {
    TB_VAD_WINDOW = 320,   /* 20 ms at 16 kHz */
    TB_VAD_MAX = 160000,
    TB_VAD_PRE_ROLL = 3840,
    TB_VAD_PAUSE = 10240
};

typedef struct {
    int buffered;
    int quiet;
    int voiced;
} TBVad;

/* Classify one PCM window without mutating the batch segmenter. */
int tb_vad_is_voice(const int16_t *pcm, int count, int quietSpeech);

/* Feed one full window, or a final partial window with end set. The signed
   result tells the caller how many buffered samples to publish: positive
   for ASR, negative for a silent span. Zero means keep buffering.
   The caller retains any unconsumed suffix without altering its sample clock. */
int tb_vad_step(TBVad *state, const int16_t *pcm, int count, int quietSpeech, int end);

#endif
