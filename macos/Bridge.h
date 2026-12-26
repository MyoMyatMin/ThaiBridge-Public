#include <stddef.h>
#include <stdint.h>

void *tb_open(const char *model_directory);
void tb_close(void *model);
char *tb_pcm(const void *model, const int16_t *pcm, size_t count);
char *tb_wav(const void *model, const char *path);
void tb_free(char *text);
