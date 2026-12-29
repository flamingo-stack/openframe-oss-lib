# fleetmdm SDK

Java client for the Fleet REST API of OpenFrame's shared Fleet (the `flamingo-stack/fleetmdm`
fork). One Fleet server serves many tenants on one MySQL database; a tenant is a Fleet team, and
every request from this client is pinned to the caller's tenant by the `X-Tenant-Id` header
(`FleetTenantHeader`). Fleet then scopes a request to that team only where the fork has written a
fence for the datastore reads behind the endpoint. Everything else in Fleet still reads every
tenant's rows.

**This README is the list of Fleet endpoints OpenFrame server-side code may call.** A method is
added to `FleetMdmClient` only after every datastore read behind its endpoint has been checked,
and its row is added here in the same PR. An endpoint with no row is unverified: do not call it
from any OpenFrame module, script or tool. The browser plane has its own list, the
`allowed-endpoints` of the gateway configs (`openframe-saas-tenant` and `openframe-saas-shared`,
`configs/*/openframe-saas-gateway.yml`); that list does not protect this client, which reaches
Fleet directly.

## How to read the table

| Status | Meaning |
|---|---|
| `fenced` | Every tenant-data read behind the endpoint takes the team from the request pin. Callable. A foreign object answers as missing: 404, 204 with an empty body, or an empty page. |
| `partial` | Fenced except for a named parameter. Callable only without it; the Note says which. |
| `unfenced` | At least one read returns other tenants' rows. Not callable until the fork fences it and the Fleet image ships. |
| `global` | No tenant-owned rows behind it (instance users, in-memory data). Safe by nature, not by a fence. |
| `unpinned` | Fleet's tenant middleware skips the path (agent-plane marker in the path). Callable only while it holds no tenant data. |

Fence names are `fleet.Datastore` methods in `server/datastore/mysql/` of the fork, wrapped in
`// >>> OPENFRAME(mysql-multitenancy)` marker blocks. How fences work, what is deliberately
unfenced and why: `openframe/docs/mysql-multitenancy-feature.md` in the fork ("Datastore fences",
"Known deferred").

## FleetMdmClient

### Hosts

| Method | Fleet endpoint | Status | Fence | Note |
|---|---|---|---|---|
| `searchHosts` | `GET /api/v1/fleet/hosts` | fenced | `ListHosts` via `applyHostFilters`; `software_title_id` resolves `SoftwareTitleByID` within the pinned team and skips the unscoped name lookup | Sends `query`, `page`, `per_page`, `order_key`, `order_direction`, `software_title_id`. Each host carries its `mdm` block (`enrollment_status`, `name`, `connected_to_fleet`), read from the fenced host's `host_mdm` row. |
| `countHosts` | `GET /api/v1/fleet/hosts/count` | partial | `CountHosts` via `applyHostFilters` | With `label_id` the count comes from `CountHostsInLabel`, which is unfenced. The client never sends `label_id`; do not add it. |
| `getHostById` | `GET /api/v1/fleet/hosts/{id}?exclude_software=true` | fenced | `Host`; nested policies, labels, packs, MDM and lock-wipe reads keyed by the fenced host | Fleet recomputes `host_issues` for the raw id before the fence (a write, no read-back), then 404s for a foreign host. |
| `getHostByIdentifier` | `GET /api/v1/fleet/hosts/identifier/{identifier}?exclude_software=true` | fenced | `HostByIdentifier` (the pinned team is appended to the `WHERE` clause); nested policies, labels, packs, MDM and lock-wipe reads keyed by the fenced host, as `getHostById` | Matches `hostname`, `osquery_host_id`, `node_key`, `uuid` and `hardware_serial` with `LIMIT 1`, so with duplicates the pick is arbitrary: the caller must check the field it meant on the returned host. A foreign or unknown identifier answers 404 -> `FleetMdmNotFoundException`. |
| `getHostVulnerabilityInventoryById` | `GET /api/v1/fleet/hosts/{id}` | fenced | as above, plus `LoadHostSoftware` keyed by the fenced host | |
| `listHostSoftware` | `GET /api/v1/fleet/hosts/{id}/software` | fenced | `HostLite` (404 for a foreign host); `ListHostSoftware` keyed by the fenced host | Installer and VPP availability joins use the host's own team. |
| `runQuery`, `runQueryAsync` | `POST /api/v1/fleet/hosts/{id}/query` | fenced | `HostLiteByID`; ad-hoc query re-homed to the pinned team by `NewQuery`; `HostIDsInTargets`, `CountHostsInTargets` | |
| `wipeHost`, `wipeMacHost` | `POST /api/v1/fleet/hosts/{id}/wipe` | fenced | `Host`; lock/wipe reads keyed by the fenced host. Windows: `WipeHostViaWindowsMDM` queues the command by the host's UUID, not its id, and resolves it only to an enrollment of the pinned tenant. Mac (`wipeMacHost`, empty body): the command goes to the hardware UUID, queued and later sent only while no other host of any tenant has it and the device's MDM enrollment records the host's tenant | 422: no MDM or an action pending; 409: already wiped. Mac: `EraseDevice` over Apple MDM (fork `openframe/docs/macos-wipe.md`; an older image answers 402); 400: Apple MDM isn't configured; 422 also for a personal Mac or a locked host. A host UUID is not unique across tenants: on a Fleet image without that enrollment fence (fleetmdm #285), a Windows wipe can reach another tenant's device with the same UUID. |
| `getHostEncryptionKey` | `GET /api/v1/fleet/hosts/{id}/encryption_key` | fenced | `HostLite` (404 for a foreign host); `GetHostDiskEncryptionKey` keyed by the fenced host; no archived key by hardware serial for a pinned request | The answer holds the recovery key in clear text: never log it, never put the body in an exception. 404 also when Fleet holds no key. Fleet records `read_host_disk_encryption_key`. `key_protector_id` is the key's BitLocker Key ID, absent for a Mac's FileVault key and a key fleetd sent without one (fork: `openframe_host_disk_encryption`, tied to the key by its SHA-256). |
| `replaceHostDiskEncryption` | `PUT /api/v1/fleet/disk_encryption/hosts` | fenced | `OpenframeReplaceHostsDiskEncryption` selects only Windows and Mac hosts of the pinned team and lifts only the pinned team's rows; the generation is kept per team | Fork endpoint (`openframe/docs/windows-disk-encryption.md`, `openframe/docs/macos-disk-encryption.md`; fleetmdm image with the `PUT`, Macs from flamingo-stack/fleetmdm#330 on). The list is the full set: every other host the tenant required is lifted, `[]` lifts them all. Foreign and missing ids and those of other platforms are dropped silently, Macs too by an older image. 409: an older generation; the last one again changes nothing. 422 with `max_lift`: the call would lift more hosts. Lifting never turns BitLocker or FileVault off. |
| `lockHost` | `POST /api/v1/fleet/hosts/{id}/lock` | fenced | `Host` (404 for a foreign host). Windows: `OpenframeHostMDMActionRefs`, `OpenframeLockWindowsHostViaScript` and `GetHostDiskEncryptionKey` keyed by the fenced host. Mac: the command goes to the hardware UUID, queued only when no other host of any tenant has it and the device's MDM enrollment records the host's tenant | Windows: a BitLocker lock queued as a script (fork `openframe/docs/windows-lock.md`). 422: fleetd doesn't run scripts, an action is pending, the host is locked, or Fleet holds no recovery key it can read. Mac: `DeviceLock` over Apple MDM (fork `openframe/docs/macos-lock.md`, fleetmdm #327; an older image answers 402). 400: Apple MDM isn't configured; 422: not enrolled, a personal Mac, Apple silicon before macOS 11.5, an action is pending, or the host is locked. 409: wiped. The answer never has the PIN. |
| `getHostUnlockPin` | `POST /api/v1/fleet/hosts/{id}/unlock` | fenced | `Host` (404 for a foreign host); lock/wipe reads keyed by the fenced host | Macs only: the 6-digit PIN of a Mac that is locked or has a pending lock (fork `openframe/docs/macos-lock.md`, fleetmdm #327). The answer holds the PIN in clear text: never log it, never put the body in an exception. Changes nothing on the Mac. 422: the Mac isn't locked. Fleet records `read_host_unlock_pin`. |
| `deleteHost` | `DELETE /api/v1/fleet/hosts/{id}` | fenced | `HostLite` (404 for a foreign host); `DeleteHost` keyed by the fenced host, and `deleteHosts` limits every host-keyed delete to the pinned team | `false` for a missing or foreign host. Also removes the host's Windows MDM enrollment, its recovery key and its profile delivery. Caller: management `FleetHostDeletionService`, after the device's agent reported its uninstall or for a wiped device. |

### Windows MDM profiles

| Method | Fleet endpoint | Status | Fence | Note |
|---|---|---|---|---|
| `createWindowsProfile` | `POST /api/v1/fleet/openframe/windows_profiles` | fenced | `OpenframeCreateWindowsProfile` resolves the pinned team; `insertOpenframeWindowsProfileHosts` selects host ids in that team | Profile and initial assignments share a transaction. |
| `listWindowsProfiles` | `GET /api/v1/fleet/openframe/windows_profiles` | fenced | `OpenframeListWindowsProfiles` filters to the pinned team and OpenFrame-managed profiles | |
| `getWindowsProfile` | `GET /api/v1/fleet/openframe/windows_profiles/{profileUuid}` | fenced | `OpenframeGetWindowsProfile` scopes the OpenFrame-managed profile to the pinned team | |
| `replaceWindowsProfileHosts` | `PUT /api/v1/fleet/openframe/windows_profiles/{profileUuid}/hosts` | fenced | `OpenframeReplaceWindowsProfileHosts` locks the profile under the pin and only accepts hosts of that team | Replaces the complete recipient set. |
| `deleteWindowsProfile` | `DELETE /api/v1/fleet/openframe/windows_profiles/{profileUuid}` | fenced | `OpenframeDeleteWindowsProfile` locks the profile under the pin and cancels outstanding delivery for that profile | |
| `getWindowsProfileStatuses` | `GET /api/v1/fleet/openframe/windows_profiles/{profileUuid}/status` | fenced | `OpenframeListWindowsProfileStatus` scopes both profile and enrolled recipients to the pinned team | Reports pending for enrolled recipients before delivery. |
| `countEnrolledWindowsProfileHosts` | `POST /api/v1/fleet/openframe/windows_profiles/enrolled_host_count` | fenced | `OpenframeCountEnrolledWindowsProfileHosts` counts only eligible hosts of the pinned team | Read-only count, with duplicate and foreign ids excluded. |
| `listEnrolledWindowsProfileHostIds` | `POST /api/v1/fleet/openframe/windows_profiles/enrolled_host_count` | fenced | Requests eligible host IDs through the same pinned team and enrollment filters as the count | OpenFrame requests all candidate IDs in one call for the profile customer picker. |
| `retryWindowsProfile` | `POST /api/v1/fleet/openframe/windows_profiles/{profileUuid}/hosts/{hostId}/resend` | fenced | `OpenframeResendWindowsProfile` locks the profile under the pin and updates only the assigned, enrolled recipient with failed status | |

### Queries and live queries

| Method | Fleet endpoint | Status | Fence | Note |
|---|---|---|---|---|
| `listScheduledQueries` | `GET /api/v1/fleet/queries` | fenced | `ListQueries` (team forced to the pin, inherited rows off) | `include_openframe_managed=1` only toggles the fork's managed-query exclusion. |
| `getQueryById`, `getScheduledQuery` | `GET /api/v1/fleet/queries/{id}` | fenced | `Query` | |
| `createScheduledQuery` | `POST /api/v1/fleet/queries` | fenced | `NewQuery` re-homes the query to the pinned team; `LabelIDsByName` | A `team_id` in the payload is overwritten by the pin. |
| `updateScheduledQuery` | `PATCH /api/v1/fleet/queries/{id}` | fenced | `Query`; `SaveQuery` verifies the row on the primary | |
| `deleteScheduledQuery` | `DELETE /api/v1/fleet/queries/id/{id}` | fenced | `Query`; `DeleteQuery` under the query's own team | |
| `addQueryHosts`, `removeQueryHosts` | `POST` / `DELETE /api/v1/fleet/queries/{id}/hosts` | fenced | `Query`; `AddQueryHosts` / `RemoveQueryHosts` drop foreign host ids | Fork endpoints (host assignments). Foreign ids are dropped silently, not rejected. |
| `runLiveQueryAsync` | `POST /api/v1/fleet/queries/run` | fenced | `Query` / `NewQuery`; `HostIDsInTargets`, `CountHostsInTargets`; campaign rows carry the tenant through the re-homed query | |

### Policies

| Method | Fleet endpoint | Status | Fence | Note |
|---|---|---|---|---|
| `listPolicies`, `listPoliciesAsync` | `GET /api/v1/fleet/global/policies` | fenced | `ListGlobalPolicies` (nil team resolves to the pin) | |
| `getPolicyById`, `getPolicy`, `getPolicyAsync` | `GET /api/v1/fleet/global/policies/{id}` | fenced | `Policy` | |
| `createPolicy`, `createPolicyAsync` | `POST /api/v1/fleet/global/policies` | fenced | `NewGlobalPolicy` re-homes to the pinned team; `LabelIDsByName` | The created policy carries the tenant's `team_id`, not null. |
| `updatePolicy`, `updatePolicyAsync` | `PATCH /api/v1/fleet/global/policies/{id}` | fenced | `Policy`; `SavePolicy` verifies on the primary | |
| `deletePolicyAsync` | `POST /api/latest/fleet/policies/delete` | fenced | `PoliciesByID`; `DeleteGlobalPolicies` filters foreign ids | |
| `addPolicyHostsAsync`, `removePolicyHostsAsync` | `POST` / `DELETE /api/v1/fleet/policies/{id}/hosts` | fenced | `Policy`; `AddPolicyHosts` / `RemovePolicyHosts` drop foreign host ids | Fork endpoints (host assignments). |

### Software and vulnerabilities

| Method | Fleet endpoint | Status | Fence | Note |
|---|---|---|---|---|
| `listSoftwareTitles` | `GET /api/latest/fleet/software/titles` | fenced | `ListSoftwareTitles` with the pinned team, including the version and CVE match of `query` and `vulnerable` | `team_id`, `min_cvss`, `max_cvss`, `exploit` are Premium-gated in Fleet; the pin applies regardless. |
| `getSoftwareTitle` | `GET /api/latest/fleet/software/titles/{id}` | fenced | `SoftwareTitleByID`, including Fleet's "as global admin" fallback | |
| `getSoftwareVersion` | `GET /api/latest/fleet/software/versions/{id}` | **unfenced** | none: the service `SoftwareByID` has no fence; the global-admin role filter selects the instance-wide host-count rows, and a NotFound falls back to a name stub from a global-admin lookup | **Called today** by api-lib `SoftwareInventoryService.cveDetails` (method reference `fleet()::getSoftwareVersion`), behind `openframe.rmm.software.fleet-paging.enabled` (true in every environment, prod included), with version ids taken from the tenant's own fenced `getSoftwareTitle` response and reading only `vulnerabilities` (catalogue data). No cross-tenant rows reach a tenant through that path today, but the endpoint answers any id in the instance, so **no new caller** until the fork fences it the way the hosts list resolves `software_version_id` within the pinned team and skips the fallback. The fence keeps this caller working: a version on the tenant's hosts has a per-team count row; a version installed since the last hourly recount may 404 until the next run, which the caller tolerates. |
| `listVulnerabilities` | `GET /api/latest/fleet/vulnerabilities` | fenced | `ListVulnerabilities`, `CountVulnerabilities` with the pinned team | An empty page reports the instance's last host-count recalculation time, not `now()`. |
| `getVulnerability` | `GET /api/latest/fleet/vulnerabilities/{cve}` | fenced | `Vulnerability`, `OSVersionsByCVE`, `SoftwareByCVE` with the pinned team | |

### Enrollment and schema

| Method | Fleet endpoint | Status | Fence | Note |
|---|---|---|---|---|
| `getEnrollSecret` | `GET /api/latest/fleet/spec/enroll_secret` | fenced | `GetEnrollSecrets` forced to the pinned team | |
| `searchOsquerySchema` | `GET /api/v1/fleet/osquery/schema/search` | unpinned, global | none: in-memory osquery schema, no datastore | The path contains `/osquery/`, so Fleet's tenant middleware skips it. Safe while it holds no tenant data. |

### Config

| Method | Fleet endpoint | Status | Fence | Note |
|---|---|---|---|---|
| `isWindowsMdmEnabled` | `GET /api/latest/fleet/config` | partial | `AppConfig` on the tenant row (`id = team id`), cached per pinned team; license, logging, email, update-interval, vulnerability and partnership settings come from the server's own config, not the datastore | Reads only `mdm.windows_enabled_and_configured`: Fleet turns it on in the tenant row with the tenant's first Windows MDM address while `FLEET_OPENFRAME_INSTANCE_WINDOWS_MDM_ENABLED` is on; a tenant without a row reads the default config, off. The answer is the tenant's whole (obfuscated) config: never log it. `ConditionalAccessMicrosoftGet` is unfenced and is read only when the Fleet server has the Microsoft compliance partner configured: OpenFrame's Fleet deployments do not set it, keep it that way. |
| `setWindowsMdmServerUrl` | `PATCH /api/latest/fleet/config` | partial | `AppConfig` and `SaveAppConfig` on the tenant row (`id = team id`); the instance MDM flags stay on the instance row | Sends only `mdm.windows_server_url`. Other keys reach instance-wide tables (`SaveABMToken`, `UpdateVPPTokenTeams`, `ApplyYaraRules`, `DeleteIntegrationsFromTeams`): never add them. `ListABMTokens` is read on every call, but without ABM keys nothing from it is written or returned. A Fleet image older than the key answers 400 (strict decoding). |

## FleetMdmSetupClient

Used once per tenant by management to create the tenant's Fleet API user. These endpoints touch
instance-wide users and sessions, not tenant rows.

| Method | Fleet endpoint | Status | Note |
|---|---|---|---|
| `setup` | `POST /api/v1/setup` | global | Mounted by Fleet only while initial setup is required; runs outside the tenant middleware. |
| `login` | `POST /api/v1/fleet/login` | global | Users are instance-wide. |
| `createApiOnlyUser` | `POST /api/v1/fleet/users/admin` | global | Send `global_role` only. A `teams` payload is validated against every tenant's team list; never send one. |

## Adding a method

1. Find the endpoint's handler in `server/service/` of the fork and list every `fleet.Datastore`
   method it reaches: the main query, the count statement, any second "details" or "versions"
   query, any fallback or "as global admin" lookup.
2. For each, confirm a `mysql-multitenancy` marker block inside the function (or inside the
   private helper it builds its query with, such as `applyHostFilters`) that takes the team from
   the context. `git grep -n "OPENFRAME(mysql-multitenancy)" -- server/datastore/mysql/<file>.go`.
   The fork's feature doc lists the fenced functions and the deliberate exceptions.
3. All fenced: add the method, handle 404 / 204 / empty page for another tenant's object, and
   add the row above in the same PR.
4. Anything unfenced: stop. The fence lands in the fork first and ships in the Fleet image; the
   SDK method follows. When checking whether a method is used, search for method references
   (`::methodName`) as well as calls. A function that crons or vulnerability processing also call must not be
   fenced itself; the request-path caller is scoped instead.
5. Never work around a 404 or an empty page with a second lookup as a different user: that is the
   fallback the fences exist to prevent.

A sync of the fork from upstream can move a query out from under its marker. After each sync,
re-check every row of this table against the fork before bumping the Fleet image.

## Tenant header

`FleetMdmClient(baseUrl, apiToken, tenantId)` sends `X-Tenant-Id: <tenantId>` on every request.
With multi-tenancy enabled, Fleet rejects a request without it (401 `missing tenant`) and
creates a team for an unknown UUID, so the id must be the platform tenant UUID and must come from
configuration (`TENANT_ID`), never from user input. `FleetTenantHeader.validate` fails at startup
when the flag is on and the id is blank.
