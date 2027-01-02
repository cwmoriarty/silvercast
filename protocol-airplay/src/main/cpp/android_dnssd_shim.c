#include <stdlib.h>
#include <string.h>
#include "dnssd.h"
#include "dnssdint.h"

/*
 * Android NsdManager handles mDNS advertisement from Kotlin (AirPlayMdnsAdvertiser).
 * This shim satisfies UxPlay's dnssd_private_* symbols while dnssd.c manages
 * name, hw_addr, features, and Ed25519 public key (pk).
 */
typedef struct {
    int dummy;
} android_dnssd_private_t;

void *dnssd_private_init(dnssd_t *dnssd_public, int *error) {
    (void) dnssd_public;
    if (error) *error = DNSSD_ERROR_NOERROR;
    return calloc(1, sizeof(android_dnssd_private_t));
}

void dnssd_private_destroy(void *dnssd_private) {
    free(dnssd_private);
}

void dnssd_private_unregister(void *dnssd_private) {
    (void) dnssd_private;
}

void dnssd_error_text(int *error, const char *appname) {
    (void) error;
    (void) appname;
}

int dnssd_register_raop(dnssd_t *dnssd, unsigned short port) {
    (void) dnssd;
    (void) port;
    return 1;
}

int dnssd_register_airplay(dnssd_t *dnssd, unsigned short port) {
    (void) dnssd;
    (void) port;
    return 1;
}

void dnssd_unregister_raop(dnssd_t *dnssd) {
    (void) dnssd;
}

void dnssd_unregister_airplay(dnssd_t *dnssd) {
    (void) dnssd;
}

const char *dnssd_get_raop_txt(dnssd_t *dnssd, int *length) {
    (void) dnssd;
    if (length) *length = 0;
    return "";
}

const char *dnssd_get_airplay_txt(dnssd_t *dnssd, int *length) {
    (void) dnssd;
    if (length) *length = 0;
    return "";
}

int dnssd_get_service_fd(dnssd_t *dnssd, int service) {
    (void) dnssd;
    (void) service;
    return -1;
}

int dnssd_process_service(dnssd_t *dnssd, int service) {
    (void) dnssd;
    (void) service;
    return 0;
}
