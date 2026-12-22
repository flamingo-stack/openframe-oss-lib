package com.openframe.stream.handler.software;

import com.openframe.sdk.fleetmdm.model.HostSoftwareTitle;

import java.util.List;

public record FleetHostSoftware(List<HostSoftwareTitle> titles, boolean complete) {
}
