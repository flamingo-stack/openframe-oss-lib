package com.openframe.data.document.audit;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum RemoteTunnelKind {
    DESKTOP("desktop"),
    DESKTOP_WATCH("desktop_watch"),
    TERMINAL("terminal"),
    FILES("files"),
    TCP_FORWARD("tcp_forward"),
    UDP_FORWARD("udp_forward"),
    RELAY("relay"),
    LOCAL_RELAY("local_relay"),
    WEB_SSH("web_ssh"),
    WEB_SFTP("web_sftp"),
    WEB_RDP("web_rdp"),
    WEB_VNC("web_vnc"),
    MESSENGER("messenger");

    private final String value;
}
