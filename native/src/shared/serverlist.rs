use crate::http;
use serde_json::Value;
use std::collections::HashSet;

const SERVERLIST_URL: &str = "https://firefox.settings.services.mozilla.com/v1/buckets/main/collections/vpn-serverlist/records";

#[derive(Clone)]
pub struct Country {
    pub code: String,
    pub name: String,
    pub locked: bool,
    pub servers: Vec<Server>,
}

#[derive(Clone)]
pub struct Server {
    pub hostname: String,
    pub port: u16,
    pub quarantined: bool,
}

pub fn read_cache(path: &std::path::Path) -> Result<Vec<Country>, String> {
    let bytes = std::fs::read(path).map_err(|_| "No saved VPN locations are available.")?;
    parse_usable_countries(&bytes)
}

pub fn fetch_countries(
    cache: Option<&std::path::Path>,
    proxy: Option<std::net::SocketAddr>,
) -> Result<Vec<Country>, String> {
    let response = match proxy {
        Some(proxy) => http::get_via_proxy_limited(SERVERLIST_URL, proxy, 4_000_000)?,
        None => http::get(SERVERLIST_URL, &[])?,
    };
    if !(200..300).contains(&response.status) {
        return Err(format!(
            "Could not load Mozilla's current server list (HTTP {}).",
            response.status
        ));
    }
    let countries = parse_usable_countries(&response.body)?;
    if let Some(path) = cache.filter(|_| !crate::operation::is_cancelled()) {
        static CACHE_WRITE: std::sync::Mutex<()> = std::sync::Mutex::new(());
        if let Ok(_guard) = CACHE_WRITE.lock() {
            let temp = path.with_extension("tmp");
            if std::fs::write(&temp, &response.body).is_ok() {
                let _ = std::fs::rename(temp, path);
            }
        }
    }
    Ok(countries)
}

fn parse_usable_countries(bytes: &[u8]) -> Result<Vec<Country>, String> {
    let mut countries = parse_countries(bytes)?;
    countries.retain(|country| {
        country.code.len() == 2
            && country.code.bytes().all(|byte| byte.is_ascii_alphabetic())
            && country.servers.iter().any(|server| {
                !server.quarantined && server.hostname.ends_with(".fastly-masque.net")
            })
    });
    if countries.is_empty() {
        return Err("Mozilla's server list has no usable VPN locations.".into());
    }
    Ok(countries)
}

fn parse_countries(bytes: &[u8]) -> Result<Vec<Country>, String> {
    let document: Value = serde_json::from_slice(bytes)
        .map_err(|error| format!("Mozilla's server list was not valid JSON: {error}"))?;
    let records = document
        .get("data")
        .and_then(Value::as_array)
        .ok_or("Mozilla's server list has no data records.")?;
    let mut seen = HashSet::new();
    let mut countries = Vec::new();

    for record in records {
        let Some(code) = record.get("code").and_then(Value::as_str) else {
            continue;
        };
        if code.is_empty()
            || code == "REC"
            || record["name"].as_str() == Some("CatchAll Anycast")
            || !seen.insert(code.to_owned())
        {
            continue;
        }
        let servers = record
            .get("cities")
            .and_then(Value::as_array)
            .into_iter()
            .flatten()
            .filter_map(|city| city.get("servers").and_then(Value::as_array))
            .flatten()
            .filter_map(|server| {
                let hostname = server.get("hostname")?.as_str()?.to_owned();
                if hostname.is_empty() {
                    return None;
                }
                Some(Server {
                    hostname,
                    port: server
                        .get("port")
                        .and_then(Value::as_u64)
                        .and_then(|port| u16::try_from(port).ok())
                        .unwrap_or(443),
                    quarantined: server
                        .get("quarantined")
                        .and_then(Value::as_bool)
                        .unwrap_or(false),
                })
            })
            .collect();
        countries.push(Country {
            code: code.to_owned(),
            name: record
                .get("name")
                .and_then(Value::as_str)
                .filter(|name| !name.is_empty())
                .unwrap_or(code)
                .to_owned(),
            locked: record
                .get("locked")
                .and_then(Value::as_bool)
                .unwrap_or(false),
            servers,
        });
    }
    countries.sort_by(|left, right| left.name.cmp(&right.name));
    if countries.is_empty() {
        return Err("Mozilla's current server list contains no countries.".into());
    }
    Ok(countries)
}
