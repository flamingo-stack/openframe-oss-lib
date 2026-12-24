package com.openframe.core.email;

import java.util.Locale;
import java.util.Set;

public final class PublicMailDomains {

    private static final Set<String> NAMES = Set.of(
            "gmail.com", "googlemail.com", "yahoo.com", "outlook.com", "hotmail.com", "live.com", "msn.com",
            "icloud.com", "me.com", "mac.com", "aol.com", "gmx.com", "gmx.net", "proton.me", "protonmail.com",
            "fastmail.com", "mail.com", "zoho.com", "tutanota.com", "tuta.com", "yandex.com", "mail.ru",
            "inbox.com", "qq.com", "163.com", "126.com", "naver.com", "daum.net", "hanmail.net", "web.de", "gmx.de",
            "t-online.de", "libero.it", "wp.pl", "o2.pl", "onet.pl", "seznam.cz", "rambler.ru", "ukr.net", "i.ua",
            "meta.ua", "orange.fr", "laposte.net", "btinternet.com", "sky.com", "att.net", "sbcglobal.net",
            "verizon.net", "comcast.net", "cox.net", "charter.net", "earthlink.net", "mailbox.org", "posteo.de",
            "hushmail.com", "mailfence.com", "startmail.com", "runbox.com");

    private PublicMailDomains() {
    }

    public static Set<String> names() {
        return NAMES;
    }

    public static boolean isPublic(String domain) {
        if (domain == null) {
            return false;
        }
        String name = domain.strip().toLowerCase(Locale.ROOT);
        return NAMES.contains(name);
    }
}
