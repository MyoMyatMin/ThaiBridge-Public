#include "../Bridge.h"
#include <stdlib.h>

/* Storage-only tests must never invoke the ASR adapter. */
void *tb_open(const char *model_directory) { abort(); }
void tb_close(void *model) { abort(); }
void *tb_keywords_open(void *model, const char *directory, const char *list) { abort(); }
void tb_keywords_close(void *entries) { abort(); }
char *tb_pcm_keywords(const void *model, const int16_t *pcm, size_t len, const void *entries, char **boosted) { abort(); }
char *tb_pcm(const void *model, const int16_t *pcm, size_t count) { abort(); }
char *tb_wav(const void *model, const char *path) { abort(); }
void tb_free(char *text) { abort(); }
