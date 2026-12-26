#include <stddef.h>
#include <stdint.h>
#include "../shared/audio/vad.h"

void *tb_open(const char *model_directory);
void tb_close(void *model);
void *tb_keywords_open(void *model, const char *directory, const char *list);
void tb_keywords_close(void *entries);
char *tb_pcm_keywords(const void *model, const int16_t *pcm, size_t len, const void *entries, char **boosted);
char *tb_pcm(const void *model, const int16_t *pcm, size_t count);
char *tb_wav(const void *model, const char *path);
void tb_free(char *text);

