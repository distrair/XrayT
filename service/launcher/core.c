#define _POSIX_C_SOURCE 200809L
#include <dlfcn.h>
#include <errno.h>
#include <json-c/json.h>
#include <semaphore.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static char *(*invoke)(char *);
static void (*release)(char *);
static sem_t stop;

// A signal may arrive on a libXray thread, including during startup.
// Only the main thread should call stopXray.
static void request_stop(int sig) {
    (void)sig;
    int saved = errno;
    sem_post(&stop);
    errno = saved;
}

static int fail(const char *error) {
    fprintf(stderr, "Failed to start: %s\n", error);
    return EXIT_FAILURE;
}

static int call_core(const char *method, const char *config) {
    json_object *request = json_object_new_object();
    json_object_object_add(request, "apiVersion", json_object_new_int(3));
    json_object_object_add(request, "method", json_object_new_string(method));
    if (config) {
        json_object *payload = json_object_new_object();
        json_object_object_add(payload, "xrayJson", json_object_new_string(config));
        json_object_object_add(request, "payload", payload);
    }
    char *result = invoke((char *)json_object_to_json_string_ext(request, JSON_C_TO_STRING_PLAIN));
    json_object_put(request);
    if (!result) return fail("no response from libXray");
    json_object *response = json_tokener_parse(result);
    release(result);
    if (!response) return fail("invalid response from libXray");

    int status = EXIT_SUCCESS;
    json_object *success = json_object_object_get(response, "success");
    if (!json_object_is_type(success, json_type_boolean) || !json_object_get_boolean(success)) {
        const char *error = json_object_get_string(json_object_object_get(response, "error"));
        status = fail(error && *error ? error : "libXray request failed");
    }
    json_object_put(response);
    return status;
}

int main(int argc, char **argv) {
    if (argc != 2 || (strcmp(argv[1], "--core") && strcmp(argv[1], "--test-core")))
        return fail("expected --core or --test-core");
    int test = !strcmp(argv[1], "--test-core");
    struct sigaction action = {.sa_handler = request_stop, .sa_flags = SA_RESTART};
    sigemptyset(&action.sa_mask);
    if (sem_init(&stop, 0, 0) || sigaction(SIGTERM, &action, NULL) || sigaction(SIGINT, &action, NULL))
        return fail("cannot initialize shutdown handler");

    // Load only the adjacent bundled artifact. Its Go runtime stays until exit.
    void *lib = dlopen("$ORIGIN/lib/libXray.so", RTLD_NOW | RTLD_LOCAL);
    if (!lib) return fail("cannot load bundled libXray.so");
    invoke = dlsym(lib, "CGoInvoke");
    release = dlsym(lib, "CGoFree");
    if (!invoke || !release) return fail("missing libXray entry points");

    char *config = NULL;
    size_t capacity = 0;
    ssize_t size = getdelim(&config, &capacity, '\0', stdin);
    if (size <= 0 || !feof(stdin)) {
        free(config);
        return fail("cannot read Xray configuration");
    }
    int status = call_core(test ? "testXray" : "runXray", config);
    free(config);
    if (test || status != EXIT_SUCCESS) return status;

    puts("Xray started");
    fflush(stdout);
    while (sem_wait(&stop) && errno == EINTR) {}
    return call_core("stopXray", NULL);
}
