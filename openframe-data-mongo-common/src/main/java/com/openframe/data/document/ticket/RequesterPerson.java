package com.openframe.data.document.ticket;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RequesterPerson {

    private String profileId;
    private RequesterSource source;
    private String name;
    private String phone;

    public static RequesterPerson of(String profileId, RequesterSource source) {
        return RequesterPerson.builder().profileId(profileId).source(source).build();
    }
}
