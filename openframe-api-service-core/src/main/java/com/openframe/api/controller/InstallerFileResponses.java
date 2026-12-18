package com.openframe.api.controller;

import com.openframe.api.service.installer.InstallerDownload;
import lombok.experimental.UtilityClass;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

@UtilityClass
class InstallerFileResponses {

    static ResponseEntity<byte[]> attachment(InstallerDownload download) {
        String fileName = download.getFileName();
        String contentDisposition = ContentDisposition.attachment().filename(fileName).build().toString();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, contentDisposition)
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(download.getContent());
    }
}
