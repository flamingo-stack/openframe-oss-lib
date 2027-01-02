package com.openframe.data.model;

import com.openframe.data.document.device.Machine;

import java.util.Set;

public interface ClientRequesterAccounts {

    Set<String> accountIdsOf(Machine machine);

    Set<String> accountIdsOfPerson(String personId);
}
