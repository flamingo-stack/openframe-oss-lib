use std::collections::HashMap;

use tracing::warn;
use windows::core::{ComInterface, BSTR};
use windows::Win32::Foundation::{VARIANT_FALSE, VARIANT_TRUE};
use windows::Win32::System::Com::{CoCreateInstance, CLSCTX_ALL};
use windows::Win32::System::UpdateAgent::{
    IUpdate, IUpdateCollection, IUpdateInstaller2, IUpdateSession, UpdateCollection, UpdateSession,
};

use super::model::{search_criteria, ReadError, Reading, UpdateId};
use super::session::{
    Attempt, Found, Gate, Installation, OperationResult, Source, UpdateSession as Session,
};
use super::wua::{search_ended, update, ComApartment};
use crate::platform::keep_awake::KeepAwake;

const CLIENT_APPLICATION_ID: &str = "OpenFrame";

/// A Windows Update session that installs; Windows stays awake while it is open.
pub(super) struct WuaSession {
    found: HashMap<UpdateId, IUpdate>,
    session: IUpdateSession,
    _awake: KeepAwake,
    _apartment: ComApartment,
}

impl WuaSession {
    pub(super) fn open() -> Reading<Self> {
        let apartment = ComApartment::enter()?;
        let session = unsafe {
            let session: IUpdateSession = CoCreateInstance(&UpdateSession, None, CLSCTX_ALL)
                .map_err(ReadError::com("UpdateSession"))?;
            session
                .SetClientApplicationID(&BSTR::from(CLIENT_APPLICATION_ID))
                .map_err(ReadError::com("ClientApplicationID"))?;
            session
        };
        Ok(Self {
            found: HashMap::new(),
            session,
            _awake: KeepAwake::begin(),
            _apartment: apartment,
        })
    }

    fn collection(&self, ids: &[UpdateId]) -> Reading<IUpdateCollection> {
        unsafe {
            let collection: IUpdateCollection =
                CoCreateInstance(&UpdateCollection, None, CLSCTX_ALL)
                    .map_err(ReadError::com("UpdateCollection"))?;
            for id in ids {
                collection
                    .Add(self.update(id)?)
                    .map_err(ReadError::com("UpdateCollection.Add"))?;
            }
            Ok(collection)
        }
    }

    fn update(&self, id: &UpdateId) -> Reading<&IUpdate> {
        self.found.get(id).ok_or_else(|| ReadError {
            step: "WUA",
            hresult: None,
            message: format!("{id} was not found in this session"),
        })
    }
}

impl Session for WuaSession {
    fn gate(&mut self) -> Gate {
        let inventory = super::read::read_inventory();
        let unread = inventory.unread();
        if !unread.is_empty() {
            let took_ms = inventory.read_duration_ms;
            warn!(
                ?unread,
                took_ms, "Windows did not answer all that is asked before an update step"
            );
        }
        Gate {
            reboot_pending: inventory.reboot_pending,
            manageability: super::gate::manageability(&inventory),
        }
    }

    fn lift_pause(&mut self) -> std::io::Result<bool> {
        super::pause::take_over_and_resume()
    }

    fn find(&mut self, ids: &[UpdateId], source: Source) -> Reading<Vec<Found>> {
        self.found.clear();
        if ids.is_empty() {
            return Ok(Vec::new());
        }
        let criteria = search_criteria(ids);
        let mut found = Vec::new();
        unsafe {
            let searcher = self
                .session
                .CreateUpdateSearcher()
                .map_err(ReadError::com("CreateUpdateSearcher"))?;
            let online = if source == Source::Online {
                VARIANT_TRUE
            } else {
                VARIANT_FALSE
            };
            searcher
                .SetOnline(online)
                .map_err(ReadError::com("SetOnline"))?;
            let result = searcher
                .Search(&BSTR::from(criteria))
                .map_err(ReadError::com("Search"))?;
            let code = result.ResultCode().map_err(ReadError::com("Search"))?;
            if !search_ended(code) {
                return Err(ReadError {
                    step: "Search",
                    hresult: None,
                    message: format!("the search ended with result code {}", code.0),
                });
            }
            let updates = result.Updates().map_err(ReadError::com("Search"))?;
            for index in 0..updates.Count().map_err(ReadError::com("Search"))? {
                let item = updates.get_Item(index).map_err(ReadError::com("Search"))?;
                let identity = item.Identity().map_err(ReadError::com("Identity"))?;
                let id = UpdateId::new(
                    &identity
                        .UpdateID()
                        .map_err(ReadError::com("Identity"))?
                        .to_string(),
                    identity
                        .RevisionNumber()
                        .map_err(ReadError::com("Identity"))?,
                );
                found.push(Found {
                    id: id.clone(),
                    update: update(&item).map_err(ReadError::com("Update"))?,
                    is_installed: item
                        .IsInstalled()
                        .map_err(ReadError::com("IsInstalled"))?
                        .as_bool(),
                    is_hidden: item
                        .IsHidden()
                        .map_err(ReadError::com("IsHidden"))?
                        .as_bool(),
                });
                self.found.insert(id, item);
            }
        }
        Ok(found)
    }

    fn accept_eula(&mut self, id: &UpdateId) -> Reading<()> {
        unsafe { self.update(id)?.AcceptEula() }.map_err(ReadError::com("AcceptEula"))
    }

    fn download(&mut self, ids: &[UpdateId]) -> Reading<Vec<(UpdateId, Attempt)>> {
        let collection = self.collection(ids)?;
        unsafe {
            let downloader = self
                .session
                .CreateUpdateDownloader()
                .map_err(ReadError::com("CreateUpdateDownloader"))?;
            downloader
                .SetUpdates(&collection)
                .map_err(ReadError::com("Download"))?;
            let result = downloader.Download().map_err(ReadError::com("Download"))?;
            ids.iter()
                .enumerate()
                .map(|(index, id)| {
                    let one = result
                        .GetUpdateResult(index as i32)
                        .map_err(ReadError::com("Download"))?;
                    Ok((
                        id.clone(),
                        Attempt {
                            result: OperationResult::from_code(
                                one.ResultCode().map_err(ReadError::com("Download"))?.0,
                            ),
                            hresult: one.HResult().map_err(ReadError::com("Download"))?,
                            reboot_required: false,
                        },
                    ))
                })
                .collect()
        }
    }

    fn install(&mut self, ids: &[UpdateId]) -> Reading<Installation> {
        let collection = self.collection(ids)?;
        unsafe {
            let installer: IUpdateInstaller2 = self
                .session
                .CreateUpdateInstaller()
                .and_then(|installer| installer.cast())
                .map_err(ReadError::com("CreateUpdateInstaller"))?;
            installer
                .SetForceQuiet(VARIANT_TRUE)
                .map_err(ReadError::com("ForceQuiet"))?;
            installer
                .SetAllowSourcePrompts(VARIANT_FALSE)
                .map_err(ReadError::com("AllowSourcePrompts"))?;
            installer
                .SetUpdates(&collection)
                .map_err(ReadError::com("Install"))?;
            if installer
                .RebootRequiredBeforeInstallation()
                .map_err(ReadError::com("RebootRequiredBeforeInstallation"))?
                .as_bool()
            {
                return Ok(Installation::RestartFirst);
            }
            let result = installer.Install().map_err(ReadError::com("Install"))?;
            let updates = ids
                .iter()
                .enumerate()
                .map(|(index, id)| {
                    let one = result
                        .GetUpdateResult(index as i32)
                        .map_err(ReadError::com("Install"))?;
                    Ok((
                        id.clone(),
                        Attempt {
                            result: OperationResult::from_code(
                                one.ResultCode().map_err(ReadError::com("Install"))?.0,
                            ),
                            hresult: one.HResult().map_err(ReadError::com("Install"))?,
                            reboot_required: one
                                .RebootRequired()
                                .map_err(ReadError::com("Install"))?
                                .as_bool(),
                        },
                    ))
                })
                .collect::<Reading<Vec<_>>>()?;
            Ok(Installation::Ran {
                updates,
                reboot_required: result
                    .RebootRequired()
                    .map_err(ReadError::com("Install"))?
                    .as_bool(),
            })
        }
    }
}
