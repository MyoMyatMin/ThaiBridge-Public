#include "vad.h"

int tb_vad_is_voice(const int16_t *pcm, int count, int quietSpeech) {
    const int floor = quietSpeech ? 25 : 53;
    int64_t energy = 0;
    for (int i = 0; i < count; ++i) {
        const int sample = pcm[i];
        if (sample >= 4 * floor || sample <= -4 * floor) return 1;
        energy += (int64_t)sample * sample;
    }
    return count > 0 && energy >= (int64_t)count * floor * floor;
}

int tb_vad_step(TBVad *state, const int16_t *pcm, int count, int quietSpeech, int end) {
    /* Favor recall: marginal or brief energy is sent to ASR. There is no
       onset debounce that could remove a soft syllable or a short utterance. */
    if (tb_vad_is_voice(pcm, count, quietSpeech)) {
        state->voiced = 1;
        state->quiet = 0;
    } else {
        state->quiet += count;
    }
    state->buffered += count;

    int keep = 0;
    if (!end) {
        if (state->voiced && state->quiet >= TB_VAD_PAUSE) {
            keep = TB_VAD_PRE_ROLL;
        } else if (state->buffered >= TB_VAD_MAX) {
            /* Keep available context on either side of a cut in silence. */
            if (!state->voiced || state->quiet >= 2 * TB_VAD_PRE_ROLL) keep = TB_VAD_PRE_ROLL;
        } else {
            return 0;
        }
    }

    const int length = state->buffered - keep;
    const int decision = state->voiced ? length : -length;
    *state = (TBVad){.buffered = keep, .quiet = keep};
    return decision;
}
