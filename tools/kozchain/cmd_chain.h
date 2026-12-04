#ifndef KOZ_CMD_CHAIN_H
#define KOZ_CMD_CHAIN_H

/* Full real_cred chain: leak, UAF write primitive, uinput carrier,
 * task discovery, forged cred, permissive window, manager late-load. */
int koz_cmd_chain(const char *manager);

#endif
