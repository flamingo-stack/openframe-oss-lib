/// Reads the WebView2 EdgeUpdate client version ("pv") from the given registry hive.
pub(crate) fn webview2_version(hive: winreg::HKEY) -> Option<String> {
    use winreg::enums::KEY_READ;
    use winreg::RegKey;

    const CLIENT: &str =
        r"SOFTWARE\Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}";
    const CLIENT_WOW: &str =
        r"SOFTWARE\WOW6432Node\Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}";

    [CLIENT_WOW, CLIENT].iter().find_map(|path| {
        RegKey::predef(hive)
            .open_subkey_with_flags(path, KEY_READ)
            .ok()
            .and_then(|k| k.get_value::<String, _>("pv").ok())
            .map(|v| v.trim().to_string())
            .filter(|v| !v.is_empty() && v != "0.0.0.0")
    })
}
