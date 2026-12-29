//! Loads the images with an address. GPUI has no HTTP client for the desktop.
//!
//! GPUI calls the client on a thread of its background pool and limits the size of an image. So the
//! client can block that thread, and it must enforce only the time.

use std::io::Read;
use std::pin::Pin;
use std::time::Duration;

use gpui::http_client::http::HeaderValue;
use gpui::http_client::{
    AsyncBody, HttpClient, RedirectPolicy, Request, RequestTimeout, Response, Url,
};
use ureq::Agent;
use ureq::tls::{RootCerts, TlsConfig, TlsProvider};

/// The time for a request that has no limit of its own.
const DEFAULT_TIMEOUT: Duration = Duration::from_secs(60);

/// The largest body that the client reads. GPUI accepts 32 MiB for an image, and gives a better error
/// for a larger one, so the client reads 1 byte more.
const MAX_BODY_BYTES: u64 = 32 * 1024 * 1024 + 1;

const MAX_REDIRECTS: u32 = 10;

type Sent = Pin<Box<dyn Future<Output = gpui::Result<Response<AsyncBody>>> + Send>>;

pub struct DesktopHttpClient {
    agent: Agent,
}

impl DesktopHttpClient {
    pub fn new() -> Self {
        let tls = TlsConfig::builder()
            .provider(TlsProvider::NativeTls)
            .root_certs(RootCerts::PlatformVerifier)
            .build();
        let config = Agent::config_builder()
            .tls_config(tls)
            // GPUI makes the error for a status such as 404.
            .http_status_as_error(false)
            .user_agent("gpui4s")
            .build();
        Self {
            agent: config.new_agent(),
        }
    }
}

impl HttpClient for DesktopHttpClient {
    fn user_agent(&self) -> Option<&HeaderValue> {
        None
    }

    fn proxy(&self) -> Option<&Url> {
        None
    }

    fn send(&self, request: Request<AsyncBody>) -> Sent {
        let agent = self.agent.clone();
        Box::pin(async move { send(&agent, request) })
    }
}

/// It sends no body, because GPUI only loads images.
fn send(agent: &Agent, request: Request<AsyncBody>) -> gpui::Result<Response<AsyncBody>> {
    let (parts, _body) = request.into_parts();
    let timeout = parts
        .extensions
        .get::<RequestTimeout>()
        .map_or(DEFAULT_TIMEOUT, |timeout| timeout.0);
    let redirects = match parts.extensions.get::<RedirectPolicy>() {
        Some(RedirectPolicy::FollowAll) => MAX_REDIRECTS,
        Some(RedirectPolicy::FollowLimit(limit)) => *limit,
        Some(RedirectPolicy::NoFollow) | None => 0,
    };
    let request = agent
        .configure_request(Request::from_parts(parts, ()))
        .timeout_global(Some(timeout))
        .max_redirects(redirects)
        .build();
    let (parts, body) = agent.run(request)?.into_parts();
    let mut bytes = Vec::new();
    body.into_reader()
        .take(MAX_BODY_BYTES)
        .read_to_end(&mut bytes)?;
    Ok(Response::from_parts(parts, AsyncBody::from(bytes)))
}

#[cfg(test)]
mod tests {
    use std::io::{BufRead, BufReader, Write};
    use std::net::{TcpListener, TcpStream};
    use std::task::{Context, Poll, Waker};
    use std::time::Instant;

    use gpui::http_client::HttpRequestExt;

    use super::*;

    /// Answers each connection on another thread, and gives the address of the server.
    fn serve(answer: fn(&str, &mut TcpStream)) -> String {
        let listener = TcpListener::bind("127.0.0.1:0").expect("a free port");
        let address = listener.local_addr().expect("the port is open");
        std::thread::spawn(move || {
            for stream in listener.incoming() {
                let mut stream = stream.expect("a connection");
                let mut lines = BufReader::new(stream.try_clone().expect("a copy")).lines();
                let first = lines.next().and_then(Result::ok).unwrap_or_default();
                // The rest of the request must be read before the connection closes.
                while lines
                    .next()
                    .and_then(Result::ok)
                    .is_some_and(|line| !line.is_empty())
                {}
                let path = first.split(' ').nth(1).unwrap_or_default().to_owned();
                answer(&path, &mut stream);
            }
        });
        format!("http://{address}")
    }

    fn respond(stream: &mut TcpStream, status: &str, headers: &str, body: &[u8]) {
        let length = body.len();
        let head = format!(
            "HTTP/1.1 {status}\r\nconnection: close\r\ncontent-length: {length}\r\n{headers}\r\n"
        );
        // The client can close the connection before it read all.
        let _ = stream.write_all(head.as_bytes());
        let _ = stream.write_all(body);
    }

    fn pages(path: &str, stream: &mut TcpStream) {
        match path {
            "/image" => respond(stream, "200 OK", "content-type: image/png\r\n", b"bytes"),
            "/moved" => respond(stream, "302 Found", "location: /image\r\n", b""),
            "/large" => respond(
                stream,
                "200 OK",
                "",
                &vec![7; MAX_BODY_BYTES as usize + 100],
            ),
            "/slow" => std::thread::sleep(Duration::from_secs(5)),
            _ => respond(stream, "404 Not Found", "", b"no such image"),
        }
    }

    /// The client blocks, so its future is ready after the first poll.
    fn get(
        url: &str,
        redirects: RedirectPolicy,
        timeout: Duration,
    ) -> gpui::Result<(u16, Vec<u8>)> {
        let request = Request::get(url)
            .follow_redirects(redirects)
            .timeout(timeout)
            .body(AsyncBody::empty())?;
        let mut context = Context::from_waker(Waker::noop());
        let mut sent = DesktopHttpClient::new().send(request);
        let Poll::Ready(response) = sent.as_mut().poll(&mut context) else {
            panic!("the client must block");
        };
        let (parts, mut body) = response?.into_parts();
        let bytes = match &mut body.0 {
            gpui::http_client::Inner::Bytes(cursor) => cursor.get_ref().to_vec(),
            _ => panic!("the client gives bytes"),
        };
        Ok((parts.status.as_u16(), bytes))
    }

    const LONG: Duration = Duration::from_secs(20);

    #[test]
    fn it_gives_the_status_and_the_body() {
        let server = serve(pages);
        let load = |path: &str| get(&format!("{server}{path}"), RedirectPolicy::FollowAll, LONG);
        assert_eq!(load("/image").expect("valid"), (200, b"bytes".to_vec()));
        assert_eq!(load("/moved").expect("valid"), (200, b"bytes".to_vec()));
        let missing = load("/missing").expect("a status is no error");
        assert_eq!(missing, (404, b"no such image".to_vec()));
    }

    #[test]
    fn it_follows_a_redirect_only_when_the_request_allows_it() {
        let server = serve(pages);
        let moved = format!("{server}/moved");
        let (status, _) = get(&moved, RedirectPolicy::NoFollow, LONG).expect("valid");
        assert_eq!(status, 302);
    }

    #[test]
    fn it_reads_only_a_little_more_than_an_image_can_have() {
        let server = serve(pages);
        let large = format!("{server}/large");
        let (_, body) = get(&large, RedirectPolicy::FollowAll, LONG).expect("valid");
        assert_eq!(body.len() as u64, MAX_BODY_BYTES);
    }

    #[test]
    fn a_slow_server_and_a_wrong_address_give_an_error() {
        let server = serve(pages);
        let slow = format!("{server}/slow");
        let start = Instant::now();
        assert!(get(&slow, RedirectPolicy::FollowAll, Duration::from_millis(300)).is_err());
        assert!(start.elapsed() < Duration::from_secs(4));

        for url in [
            "file:///etc/hosts",
            "no-address",
            "http://127.0.0.1:1/a.png",
        ] {
            assert!(get(url, RedirectPolicy::FollowAll, LONG).is_err(), "{url}");
        }
    }

    /// Run it by hand, because it needs the network:
    /// `cargo test -p gpui4s-shim-c -- --ignored https`
    #[test]
    #[ignore = "it needs the network"]
    fn it_loads_an_image_with_https() {
        let url = "https://raw.githubusercontent.com/zed-industries/gpui/v0.3.0/crates/gpui/examples/image/app-icon.png";
        let (status, body) = get(url, RedirectPolicy::FollowAll, LONG).expect("the network works");
        assert_eq!(status, 200);
        assert!(body.starts_with(b"\x89PNG"));
        let expired = get(
            "https://expired.badssl.com/",
            RedirectPolicy::FollowAll,
            LONG,
        );
        assert!(expired.is_err(), "the certificate is not valid");
    }
}
