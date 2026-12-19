use crate::http;
use base64::{Engine as _, engine::general_purpose::URL_SAFE_NO_PAD};
use serde_json::Value;
use std::time::{Duration, Instant};
use zeroize::Zeroizing;

const TOKEN_URL: &str = "https://vpn.mozilla.org/api/v1/fpn/token";
const ACTIVATE_URL: &str = "https://vpn.mozilla.org/api/v1/fpn/activate";

pub struct Pass {
    pub token: Zeroizing<String>,
    pub expires: Instant,
}

pub fn fetch_pass(access_token: &str) -> Result<Pass, String> {
    let authorization = format!("Bearer {access_token}");
    let headers = [
        ("Authorization", authorization.as_str()),
        ("Content-Type", "application/json"),
    ];

    let mut response = http::get(TOKEN_URL, &headers)?;
    if response.status == 403 {
        if let Ok(activated) = http::post_json(ACTIVATE_URL, &headers, b"{}") {
            if (200..300).contains(&activated.status) {
                response = http::get(TOKEN_URL, &headers)?;
            }
        }
    }
    if !(200..300).contains(&response.status) {
        return Err(format_http_error(response.status, &response.body));
    }
    let document: Value = serde_json::from_slice(&response.body)
        .map_err(|_| "Mozilla returned an unreadable VPN pass.".to_owned())?;
    let token = document
        .get("token")
        .and_then(Value::as_str)
        .ok_or("Mozilla returned no VPN proxy pass.")?;
    let mut parts = token.split('.');
    let claims = parts
        .nth(1)
        .and_then(|part| URL_SAFE_NO_PAD.decode(part).ok())
        .and_then(|bytes| serde_json::from_slice::<Value>(&bytes).ok())
        .ok_or("Mozilla returned an invalid VPN pass.")?;
    let lifetime = claims["exp"]
        .as_u64()
        .and_then(|exp| exp.checked_sub(claims["nbf"].as_u64()?))
        .filter(|seconds| (30..=86400).contains(seconds))
        .ok_or("Mozilla returned an invalid VPN pass lifetime.")?;
    if !token
        .bytes()
        .all(|byte| byte.is_ascii_alphanumeric() || b"._-".contains(&byte))
    {
        return Err("Mozilla returned an invalid VPN pass.".into());
    }
    Ok(Pass {
        token: Zeroizing::new(token.to_owned()),
        expires: Instant::now() + Duration::from_secs(lifetime),
    })
}

fn format_http_error(status: u16, body: &[u8]) -> String {
    let (tag, reason) = match status {
        401 => ("[AUTH_INVALID] ", "Mozilla rejected the VPN access token"),
        403 => (
            "[AUTH_INVALID] ",
            "This Mozilla account is not entitled to Firefox VPN.",
        ),
        429 => (
            "[QUOTA_429] ",
            "The account's monthly VPN data allowance is exhausted.",
        ),
        451 => ("", "Firefox VPN is not available in this region."),
        500..=599 => ("", "Mozilla's VPN service is temporarily unavailable."),
        _ => ("", "Mozilla's VPN service refused the access request."),
    };
    let code = safe_error_code(body)
        .map(|code| format!(", {code}"))
        .unwrap_or_default();
    format!("{tag}{reason} (HTTP {status}{code})")
}

fn safe_error_code(body: &[u8]) -> Option<String> {
    let document: Value = serde_json::from_slice(body).ok()?;
    let candidate = ["code", "error_code", "error"]
        .iter()
        .find_map(|key| document.get(key).and_then(Value::as_str))?;
    let code = candidate.trim();
    if code.is_empty()
        || code.len() > 64
        || !code
            .bytes()
            .all(|byte| byte.is_ascii_alphanumeric() || b"._-".contains(&byte))
    {
        return None;
    }
    Some(code.to_owned())
}

#[cfg(test)]
mod tests {
    use super::format_http_error;

    #[test]
    fn tags_quota_and_auth_errors() {
        let e429 = format_http_error(429, br#"{"error":"quota_exceeded"}"#);
        assert!(e429.starts_with("[QUOTA_429] "));
        assert!(e429.contains("HTTP 429, quota_exceeded"));

        let e401 = format_http_error(401, b"{}");
        assert!(e401.starts_with("[AUTH_INVALID] "));
        assert!(e401.contains("HTTP 401"));

        let e403 = format_http_error(403, b"{}");
        assert!(e403.starts_with("[AUTH_INVALID] "));
        assert!(e403.contains("HTTP 403"));

        let e503 = format_http_error(503, b"{}");
        assert!(!e503.starts_with('['));
        assert!(e503.contains("HTTP 503"));
    }
}
