mod account;
#[path = "shared/auth.rs"]
mod auth;
#[path = "shared/guardian.rs"]
mod guardian;
#[path = "shared/http.rs"]
mod http;
#[path = "shared/network.rs"]
mod network;
mod operation;
#[allow(dead_code)]
#[path = "shared/proxy.rs"]
mod proxy;
#[allow(dead_code)]
#[path = "shared/routing.rs"]
mod routing;
#[path = "shared/serverlist.rs"]
mod serverlist;
#[path = "shared/udp.rs"]
mod udp;

use account::FirefoxAccount;
use jni::{
    EnvUnowned,
    objects::{JClass, JString},
};
use std::{
    net::{Ipv4Addr, SocketAddr},
    sync::{
        Mutex, OnceLock,
        atomic::{AtomicBool, Ordering},
    },
    thread,
};
use tokio_util::sync::CancellationToken;
use tun2proxy::{ArgDns, Args};
use zeroize::Zeroizing;

struct Session {
    proxy: proxy::Proxy,
    stop: CancellationToken,
    worker: Option<thread::JoinHandle<()>>,
    failed: std::sync::Arc<Mutex<Option<String>>>,
}

static SESSION: OnceLock<Mutex<Option<Session>>> = OnceLock::new();
static REGION_CACHE: OnceLock<std::path::PathBuf> = OnceLock::new();
static START_CANCEL: Mutex<Option<CancellationToken>> = Mutex::new(None);
static REGION_REFRESH: Mutex<Option<(i64, CancellationToken)>> = Mutex::new(None);
static STARTING: AtomicBool = AtomicBool::new(false);

fn session() -> &'static Mutex<Option<Session>> {
    SESSION.get_or_init(|| Mutex::new(None))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_foxholers_app_NativeCore_connect<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
    token: JString<'local>,
    country: JString<'local>,
    routing_rules: JString<'local>,
    tun_fd: jni::sys::jint,
) -> JString<'local> {
    let outcome = unowned.with_env(|env| -> jni::errors::Result<_> {
        let token = token.to_string();
        let country = country.to_string();
        let routing_rules = routing_rules.to_string();
        let result = connect(token, country, routing_rules, tun_fd);
        env.new_string(result)
    });
    outcome.resolve::<jni::errors::LogErrorAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_foxholers_app_NativeCore_validateRoutingRules<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
    rules: JString<'local>,
) -> JString<'local> {
    let outcome = unowned.with_env(|env| -> jni::errors::Result<_> {
        let rules = rules.to_string();
        let result = match routing::Rules::parse(&rules) {
            Ok(_) => "OK".to_owned(),
            Err(error) => format!("ERR:{error}"),
        };
        env.new_string(result)
    });
    outcome.resolve::<jni::errors::LogErrorAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_foxholers_app_NativeCore_disconnect<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
) -> JString<'local> {
    let outcome = unowned.with_env(|env| -> jni::errors::Result<_> {
        let result = disconnect();
        env.new_string(result)
    });
    outcome.resolve::<jni::errors::LogErrorAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_foxholers_app_NativeCore_status<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
) -> JString<'local> {
    let outcome = unowned.with_env(|env| -> jni::errors::Result<_> {
        let value = session()
            .lock()
            .ok()
            .and_then(|guard| {
                guard.as_ref().map(|active| {
                    active
                        .failed
                        .lock()
                        .ok()
                        .and_then(|error| error.clone())
                        .or_else(|| active.proxy.failure())
                        .or_else(|| active.proxy.recovering().then(|| "RECOVERING".into()))
                        .unwrap_or_default()
                })
            })
            .unwrap_or_else(|| "The VPN tunnel is no longer running.".into());
        env.new_string(value)
    });
    outcome.resolve::<jni::errors::LogErrorAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_foxholers_app_NativeCore_traffic<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
) -> JString<'local> {
    let outcome = unowned.with_env(|env| -> jni::errors::Result<_> {
        let value = session()
            .lock()
            .ok()
            .and_then(|guard| {
                guard.as_ref().map(|session| {
                    serde_json::json!({
                        "received": session.proxy.traffic.received.load(Ordering::Relaxed),
                        "sent": session.proxy.traffic.sent.load(Ordering::Relaxed),
                    })
                    .to_string()
                })
            })
            .unwrap_or_else(|| "{\"received\":0,\"sent\":0}".into());
        env.new_string(value)
    });
    outcome.resolve::<jni::errors::LogErrorAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_foxholers_app_NativeCore_refreshIp<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
) -> JString<'local> {
    let outcome = unowned.with_env(|env| -> jni::errors::Result<_> {
        let local = session()
            .lock()
            .ok()
            .and_then(|guard| guard.as_ref().map(|session| session.proxy.local));
        let result = match local {
            Some(local) => network::public_ip(Some(local))
                .map(|info| {
                    serde_json::json!({
                        "ip": info.address.to_string(),
                        "place": info.place,
                        "network": info.network,
                    })
                    .to_string()
                })
                .unwrap_or_else(|error| format!("ERR:{error}")),
            None => "ERR:Connect to the VPN before refreshing the exit IP.".into(),
        };
        env.new_string(result)
    });
    outcome.resolve::<jni::errors::LogErrorAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_foxholers_app_NativeCore_pingLocations<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
) -> JString<'local> {
    let outcome =
        unowned.with_env(|env| -> jni::errors::Result<_> { env.new_string(ping_locations()) });
    outcome.resolve::<jni::errors::LogErrorAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_foxholers_app_NativeCore_setRegionCache<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
) {
    env.with_env(|_| -> jni::errors::Result<()> {
        let path = std::path::PathBuf::from(path.to_string());
        #[cfg(target_os = "android")]
        if let Some(parent) = path.parent() {
            routing::set_app_files(parent.to_owned());
        }
        let _ = REGION_CACHE.set(path);
        Ok(())
    })
    .resolve::<jni::errors::LogErrorAndDefault>();
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_foxholers_app_NativeCore_setStartCancelled<'local>(
    _env: EnvUnowned<'local>,
    _class: JClass<'local>,
    cancelled: jni::sys::jboolean,
) {
    if let Ok(mut state) = START_CANCEL.lock() {
        if cancelled {
            if let Some(token) = state.as_ref() {
                token.cancel();
            }
        } else {
            *state = Some(CancellationToken::new());
        }
    }
}

fn start_checkpoint() -> Result<(), String> {
    if operation::is_cancelled() {
        Err("Connection cancelled.".into())
    } else {
        Ok(())
    }
}

fn read_countries() -> Result<Vec<serverlist::Country>, String> {
    let path = REGION_CACHE
        .get()
        .ok_or("No saved VPN locations are available.")?;
    serverlist::read_cache(path)
}

fn refresh_countries() -> Result<Vec<serverlist::Country>, String> {
    let proxy = session()
        .lock()
        .ok()
        .and_then(|guard| guard.as_ref().map(|active| active.proxy.local));
    serverlist::fetch_countries(REGION_CACHE.get().map(|path| path.as_path()), proxy)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_foxholers_app_NativeCore_beginRegionRefresh<'local>(
    _env: EnvUnowned<'local>,
    _class: JClass<'local>,
    id: jni::sys::jlong,
) {
    if let Ok(mut refresh) = REGION_REFRESH.lock() {
        if let Some((_, previous)) = refresh.replace((id, CancellationToken::new())) {
            previous.cancel();
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_foxholers_app_NativeCore_cancelRegionRefresh<'local>(
    _env: EnvUnowned<'local>,
    _class: JClass<'local>,
    id: jni::sys::jlong,
) {
    if let Ok(mut refresh) = REGION_REFRESH.lock() {
        if refresh.as_ref().is_some_and(|(active, _)| *active == id) {
            if let Some((_, token)) = refresh.take() {
                token.cancel();
            }
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_foxholers_app_NativeCore_regions<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
    request_id: jni::sys::jlong,
) -> JString<'local> {
    let outcome = unowned.with_env(|env| -> jni::errors::Result<_> {
        let countries = if request_id == 0 {
            read_countries()
        } else {
            let token = REGION_REFRESH.lock().ok().and_then(|refresh| {
                refresh
                    .as_ref()
                    .filter(|(id, _)| *id == request_id)
                    .map(|(_, token)| token.clone())
            });
            match token {
                Some(token) => operation::with(token, refresh_countries),
                None => Err("Region refresh was cancelled.".into()),
            }
        };
        let result = countries
            .map(|countries| {
                serde_json::Value::Array(
                    countries
                        .into_iter()
                        .map(|country| {
                            serde_json::json!({
                                "code": country.code,
                                "name": country.name,
                                "locked": country.locked,
                            })
                        })
                        .collect(),
                )
                .to_string()
            })
            .unwrap_or_else(|error| format!("ERR:{error}"));
        env.new_string(result)
    });
    outcome.resolve::<jni::errors::LogErrorAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_foxholers_app_NativeCore_verifyFxASession<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
    session_token: JString<'local>,
) -> JString<'local> {
    let outcome = unowned.with_env(|env| -> jni::errors::Result<_> {
        let session_token = Zeroizing::new(session_token.to_string());
        let result = match auth::fxa_session_verified(session_token.as_str()) {
            Ok(true) => "VERIFIED".to_owned(),
            Ok(false) => "PENDING".to_owned(),
            Err(error) => format!("ERR:{error}"),
        };
        env.new_string(result)
    });
    outcome.resolve::<jni::errors::LogErrorAndDefault>()
}

fn connect(token: String, country: String, routing_rules: String, tun_fd: i32) -> String {
    if tun_fd < 0 || !auth::valid_android_auth_token(&token) {
        return "ERR:Mozilla sign-in needs to be completed again.".into();
    }
    if STARTING.swap(true, Ordering::AcqRel) {
        return "ERR:VPN is already starting.".into();
    }
    let cancellation = START_CANCEL
        .lock()
        .ok()
        .and_then(|state| state.clone())
        .unwrap_or_default();
    let result = operation::with(cancellation, || {
        connect_inner(token, country, routing_rules, tun_fd)
    });
    STARTING.store(false, Ordering::Release);
    result.unwrap_or_else(|message| format!("ERR:{message}"))
}

fn connect_inner(
    token: String,
    country: String,
    routing_rules: String,
    tun_fd: i32,
) -> Result<String, String> {
    if session()
        .lock()
        .map_err(|_| "VPN session state is unavailable.")?
        .is_some()
    {
        return Err("VPN is already connected.".into());
    }
    start_checkpoint()?;
    let countries = match read_countries() {
        Ok(countries)
            if country == "fastest"
                || country.is_empty()
                || countries.iter().any(|place| place.code == country) =>
        {
            countries
        }
        _ => refresh_countries()?,
    };
    start_checkpoint()?;
    let rules = routing::Rules::parse(&routing_rules)?.load_shield_domains()?;
    start_checkpoint()?;
    let mut candidates = Vec::new();
    for place in &countries {
        if !country.is_empty() && country != "fastest" && place.code != country {
            continue;
        }
        let max_per_country = if country.is_empty() || country == "fastest" {
            2
        } else {
            32
        };
        for server in place
            .servers
            .iter()
            .filter(|server| !server.quarantined && server.hostname.ends_with(".fastly-masque.net"))
            .take(max_per_country)
        {
            candidates.push((
                server.hostname.clone(),
                server.port,
                place.name.clone(),
                place.code.clone(),
            ));
        }
    }
    if candidates.is_empty() {
        return Err(if country.is_empty() || country == "fastest" {
            "Mozilla did not provide any available VPN servers.".into()
        } else {
            "Mozilla has no available VPN servers in the selected country.".into()
        });
    }
    candidates.truncate(96);
    let timings = network::rank_endpoints(
        candidates
            .iter()
            .map(|(host, port, _, _)| (host.clone(), *port, None))
            .collect(),
    );
    start_checkpoint()?;
    let best = timings.first().map(|(index, _)| *index).ok_or(
        "Could not reach a Firefox VPN server. Check the internet connection and try again.",
    )?;
    let (hostname, port, display_name, code) = candidates.swap_remove(best);
    let account = FirefoxAccount {
        auth_token: Zeroizing::new(token),
    };
    let server = serverlist::Server {
        hostname: hostname.clone(),
        port,
        quarantined: false,
    };
    let vpn_proxy = proxy::Proxy::start(
        account,
        server,
        Some(SocketAddr::from((Ipv4Addr::LOCALHOST, 0))),
        rules,
        false,
    )?;
    start_checkpoint()?;
    let ip = vpn_proxy
        .initial_ip
        .as_ref()
        .map(|info| info.address.to_string())
        .unwrap_or_default();
    let place = vpn_proxy
        .initial_ip
        .as_ref()
        .map(|info| info.place.clone())
        .unwrap_or_default();
    let network = vpn_proxy
        .initial_ip
        .as_ref()
        .map(|info| info.network.clone())
        .unwrap_or_default();
    let local = vpn_proxy.local;
    let stop = CancellationToken::new();
    let worker_stop = stop.clone();
    let failed = std::sync::Arc::new(Mutex::new(None));
    let worker_failed = failed.clone();
    let worker = thread::Builder::new()
        .name("foxhole-android-tunnel".into())
        .spawn(move || {
            let mut args = Args::default();
            args.proxy = match format!("socks5://{local}").as_str().try_into() {
                Ok(proxy) => proxy,
                Err(_) => {
                    if let Ok(mut error) = worker_failed.lock() {
                        *error = Some("Could not configure the VPN tunnel.".into());
                    }
                    return;
                }
            };
            args.tun_fd = Some(tun_fd);
            args.close_fd_on_drop = Some(false);
            args.dns = ArgDns::Virtual;
            args.dns_addr = "198.18.0.2"
                .parse()
                .unwrap_or(std::net::IpAddr::V4(Ipv4Addr::new(198, 18, 0, 2)));
            args.ipv6_enabled = true;
            args.verbosity = log::LevelFilter::Off;
            let runtime = match tokio::runtime::Builder::new_current_thread()
                .enable_all()
                .build()
            {
                Ok(runtime) => runtime,
                Err(_) => {
                    if let Ok(mut error) = worker_failed.lock() {
                        *error = Some("Could not start the VPN tunnel.".into());
                    }
                    return;
                }
            };
            let result = runtime.block_on(tun2proxy::general_run_async(
                args,
                1500,
                false,
                worker_stop.clone(),
            ));
            if !worker_stop.is_cancelled()
                && let Ok(mut stored) = worker_failed.lock()
            {
                *stored = Some(match result {
                    Ok(_) => "The VPN tunnel stopped unexpectedly.".to_owned(),
                    Err(error) => format!("VPN tunnel stopped: {error}"),
                });
            }
        })
        .map_err(|_| "Could not start the VPN tunnel thread.")?;
    *session()
        .lock()
        .map_err(|_| "VPN session state is unavailable.")? = Some(Session {
        proxy: vpn_proxy,
        stop,
        worker: Some(worker),
        failed,
    });
    Ok(serde_json::json!({
        "ok": true,
        "country": display_name,
        "countryCode": code,
        "server": hostname,
        "ip": ip,
        "place": place,
        "network": network
    })
    .to_string())
}

fn ping_locations() -> String {
    let Ok(countries) = read_countries().or_else(|_| refresh_countries()) else {
        return "[]".into();
    };
    let mut endpoints = Vec::new();
    let mut owners = Vec::new();
    for country in &countries {
        for server in country
            .servers
            .iter()
            .filter(|server| !server.quarantined && server.hostname.ends_with(".fastly-masque.net"))
            .take(2)
        {
            endpoints.push((server.hostname.clone(), server.port, None));
            owners.push(country.code.clone());
        }
    }
    let results = network::rank_endpoints(endpoints);
    let mut best = std::collections::HashMap::<String, u128>::new();
    for (index, elapsed) in results {
        if let Some(code) = owners.get(index) {
            best.entry(code.clone()).or_insert(elapsed.as_millis());
        }
    }
    let mut ranked = countries
        .into_iter()
        .filter_map(|country| best.get(&country.code).map(|ms| (country, *ms)))
        .collect::<Vec<_>>();
    ranked.sort_by_key(|(_, ms)| *ms);
    serde_json::Value::Array(
        ranked
            .into_iter()
            .map(|(country, ms)| {
                serde_json::json!({
                    "code": country.code,
                    "name": country.name,
                    "ping": ms
                })
            })
            .collect(),
    )
    .to_string()
}

fn disconnect() -> String {
    let Ok(mut guard) = session().lock() else {
        return "ERR:VPN session state is unavailable.".into();
    };
    let Some(mut active) = guard.take() else {
        return "".into();
    };
    drop(guard);
    active.stop.cancel();
    if let Some(worker) = active.worker.take() {
        let _ = worker.join();
    }
    active.proxy.stop_and_wait();
    String::new()
}
