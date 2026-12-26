#include "../Bridge.h"
#include <stdlib.h>

/* Storage-only tests must never invoke the ASR adapter. */
void *tb_open(const char *model_directory) { abort(); }
void tb_close(void *model) { abort(); }
char *tb_pcm(const void *model, const int16_t *pcm, size_t count) { abort(); }
char *tb_wav(const void *model, const char *path) { abort(); }
void tb_free(char *text) { abort(); }
