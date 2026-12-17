use serde::{Deserialize, Serialize};
use std::io;
use std::path::Path;
use std::process::{Command, Stdio};
use zeroize::Zeroizing;

#[derive(Clone, Deserialize, Serialize)]
pub struct Phone {
    pub name: String,
    pub ip: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub id: Option<String>,
}

#[derive(Deserialize, PartialEq, Copy, Clone)]
#[serde(rename_all = "lowercase")]
pub enum State {
    Unpaired,
    Paired,
    Ready,
    Offline,
    Unreachable,
    Refused,
    Unavailable,
    Failed,
}

#[derive(Deserialize)]
pub struct Reply {
    pub state: State,
    pub phone: Option<Phone>,
    #[serde(default)]
    pub phones: Vec<Phone>,
}

#[derive(Serialize)]
#[serde(tag = "action", rename_all = "lowercase")]
pub enum Request {
    Status,
    Discover {
        #[serde(skip)]
        manual: bool,
    },
    Pair {
        phone: Phone,
        #[serde(serialize_with = "serialize_code")]
        code: Zeroizing<String>,
        replace: Option<Phone>,
    },
}

fn serialize_code<S: serde::Serializer>(code: &str, serializer: S) -> Result<S::Ok, S::Error> {
    serializer.serialize_str(code)
}

pub fn run(request: Request) -> io::Result<Reply> {
    let executable = std::env::current_exe()?;
    let base = executable.parent().ok_or(io::ErrorKind::NotFound)?;
    let script = if base.ends_with("Contents/MacOS") {
        base.join("../Resources/mac/bridge.mjs")
    } else {
        Path::new(env!("CARGO_MANIFEST_DIR")).join("bridge.mjs")
    };
    let node = ["/opt/homebrew/bin/node", "/usr/local/bin/node"]
        .iter()
        .find(|name| Path::new(name).is_file())
        .ok_or(io::ErrorKind::NotFound)?;
    let mut child = Command::new(node)
        .arg(script)
        .env_clear()
        .env(
            "HOME",
            std::env::var_os("HOME").ok_or(io::ErrorKind::NotFound)?,
        )
        .env("PATH", "/usr/bin:/bin:/usr/local/bin:/opt/homebrew/bin")
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .spawn()?;
    let input = serde_json::to_writer(child.stdin.take().expect("Piped stdin"), &request);
    drop(request);
    let output = child.wait_with_output()?;
    input?;
    if !output.status.success() {
        return Err(io::Error::other("Fingertip helper failed"));
    }
    Ok(serde_json::from_slice(&output.stdout)?)
}
