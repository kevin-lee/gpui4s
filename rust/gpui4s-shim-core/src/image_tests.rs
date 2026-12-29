//! The images in a test window. The test platform has no graphics, so the size of an element and
//! `Shim::drawn_images` show that GPUI has an image. The browser test looks at the pixels.

use super::*;
use crate::protocol::{FlexFactor, Focusability, ImageFormat, ImageSource, ImageStyle, Overflow};

/// A red image with 40 x 30 pixels.
const PNG: &[u8] = &[
    0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x00, 0x00, 0x0d, 0x49, 0x48, 0x44, 0x52,
    0x00, 0x00, 0x00, 0x28, 0x00, 0x00, 0x00, 0x1e, 0x08, 0x02, 0x00, 0x00, 0x00, 0xd1, 0xbf, 0xcb,
    0x8a, 0x00, 0x00, 0x00, 0x29, 0x49, 0x44, 0x41, 0x54, 0x78, 0xda, 0xed, 0xcd, 0x31, 0x0d, 0x00,
    0x00, 0x08, 0xc0, 0xb0, 0xf9, 0xf7, 0x87, 0x1f, 0x64, 0xc0, 0xd1, 0xa4, 0x7f, 0x9b, 0x3a, 0x91,
    0x58, 0x2c, 0x16, 0x8b, 0xc5, 0x62, 0xb1, 0x58, 0x2c, 0x16, 0x8b, 0xff, 0xc6, 0x0b, 0x57, 0xc2,
    0xe6, 0x9e, 0xf7, 0x81, 0xe5, 0x05, 0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4e, 0x44, 0xae, 0x42,
    0x60, 0x82,
];
const SVG: &[u8] = br#"<svg xmlns="http://www.w3.org/2000/svg" width="20" height="10"><rect width="20" height="10"/></svg>"#;

fn bytes(format: ImageFormat, bytes: &[u8]) -> ImageSource {
    ImageSource::Bytes {
        format,
        bytes: bytes.into(),
    }
}

fn png() -> ImageSource {
    bytes(ImageFormat::Png, PNG)
}

fn uri(uri: &str) -> ImageSource {
    ImageSource::Uri { uri: uri.into() }
}

fn add_image(id: u64, source: ImageSource) -> Command {
    Command::AddImage {
        id: ImageId(id),
        source,
    }
}

fn remove_image(id: u64) -> Command {
    Command::RemoveImage { id: ImageId(id) }
}

fn show(node: u64, image: u64) -> Command {
    Command::SetImage {
        id: NodeId(node),
        image: ImageId(image),
    }
}

fn sized(id: u64, width: f32, height: f32) -> Command {
    style(
        id,
        vec![
            StyleProperty::Width(length(width)),
            StyleProperty::Height(length(height)),
            StyleProperty::FlexShrink(FlexFactor::new(0.0).expect("valid")),
        ],
    )
}

/// The window 1 shows 1, a column with the text 2, the `Img` 3 and the `Svg` 4 with 24 x 24 pixels.
/// The children start at the left side, so they keep their width.
fn image_app(commands: &[Command]) -> (Scala, TestApp) {
    let mut config = vec![
        create(1, NodeKind::Div),
        style(
            1,
            vec![
                StyleProperty::Display(Display::Flex),
                StyleProperty::FlexDirection(FlexDirection::Column),
                StyleProperty::AlignItems(crate::protocol::AlignItems::FlexStart),
            ],
        ),
        create(2, NodeKind::Text),
        text(2, "text"),
        create(3, NodeKind::Img),
        create(4, NodeKind::Svg),
        sized(4, 24.0, 24.0),
        insert(1, 0, 2),
        insert(1, 1, 3),
        insert(1, 2, 4),
    ];
    config.extend_from_slice(commands);
    config.push(open(1, 1));
    let scala = Scala::new(&config, no_reaction);
    let app = TestApp::launch(&scala.shim);
    (scala, app)
}

fn size_of(app: &TestApp, node: u64) -> (f32, f32) {
    let (_, _, width, height) = app.bounds(NodeId(node)).expect("the node shows");
    (width, height)
}

/// The image and the reason for each failure that Scala got.
fn failures(scala: &Scala) -> Vec<(u64, String)> {
    let events = scala.events();
    let failures = events.into_iter().filter_map(|event| match event {
        Event::ImageFailed { id, message } => Some((id.0, message)),
        _ => None,
    });
    failures.collect()
}

#[test]
fn an_image_has_its_own_size_and_a_shape_fills_its_element() {
    let (scala, app) = image_app(&[
        add_image(1, png()),
        add_image(2, bytes(ImageFormat::Svg, SVG)),
        show(3, 1),
        show(4, 2),
    ]);

    assert_eq!(size_of(&app, 3), (40.0, 30.0));
    assert_eq!(size_of(&app, 4), (24.0, 24.0));
    assert_eq!(scala.shim.drawn_images(), [1, 2]);
    assert_eq!(scala.events(), [OPENED]);

    // `Img` also shows an SVG, in the size that the file has.
    send(&scala, &app, &[show(3, 2)]);
    assert_eq!(size_of(&app, 3), (20.0, 10.0));

    // One length gives the other one, as in GPUI.
    send(
        &scala,
        &app,
        &[
            show(3, 1),
            style(3, vec![StyleProperty::Width(length(80.0))]),
        ],
    );
    assert_eq!(size_of(&app, 3), (80.0, 60.0));
    assert_eq!(failures(&scala), []);
    app.end();
}

#[test]
fn a_node_with_no_image_is_empty() {
    let (scala, app) = image_app(&[]);
    assert_eq!(size_of(&app, 3), (0.0, 0.0));
    assert!(scala.shim.drawn_images().is_empty());
    assert_eq!(failures(&scala), []);
    app.end();
}

#[test]
fn broken_bytes_give_one_event_for_each_image_and_the_app_continues() {
    let half = &PNG[..PNG.len() / 2];
    for (format, broken) in ImageFormat::ALL
        .iter()
        .flat_map(|&format| [(format, &b"broken"[..]), (format, &[])])
        .chain([(ImageFormat::Png, half), (ImageFormat::Jpeg, PNG)])
    {
        let (scala, app) = image_app(&[
            create(5, NodeKind::Img),
            insert(1, 0, 5),
            add_image(1, bytes(format, broken)),
            show(3, 1),
            show(5, 1),
        ]);
        send(&scala, &app, &[text(2, "again")]);
        send(&scala, &app, &[text(2, "still here")]);

        let failures = failures(&scala);
        assert_eq!(failures.len(), 1, "{format:?}: {failures:?}");
        assert_eq!(failures[0].0, 1);
        assert!(!failures[0].1.is_empty());
        assert_eq!(scala.shim.drawn_texts(), ["still here"]);
        assert_eq!(size_of(&app, 3), (0.0, 0.0));
        assert!(scala.shim.drawn_images().is_empty());

        // A good image can take the place.
        send(&scala, &app, &[add_image(2, png()), show(3, 2)]);
        assert_eq!(size_of(&app, 3), (40.0, 30.0));
        app.end();
    }
}

#[test]
fn a_broken_shape_gives_one_event_and_an_empty_element_gives_none() {
    let (scala, app) = image_app(&[
        add_image(1, bytes(ImageFormat::Svg, b"<svg")),
        show(4, 1),
        sized(4, 0.0, 0.0),
    ]);
    assert_eq!(failures(&scala), []);

    send(&scala, &app, &[sized(4, 24.0, 24.0)]);
    send(&scala, &app, &[text(2, "still here")]);
    let failures = failures(&scala);
    assert_eq!(failures.len(), 1, "{failures:?}");
    assert_eq!(failures[0].0, 1);
    assert_eq!(scala.shim.drawn_texts(), ["still here"]);
    assert_eq!(size_of(&app, 4), (24.0, 24.0));
    app.end();
}

#[test]
fn a_removed_image_leaves_the_memory() {
    let (scala, app) = image_app(&[
        add_image(1, png()),
        add_image(2, bytes(ImageFormat::Png, b"broken")),
        show(3, 1),
    ]);
    assert!(app.has_image(ImageId(1)));
    assert!(!app.has_image(ImageId(2)), "no node shows it");

    send(&scala, &app, &[show(3, 2)]);
    assert!(app.has_image(ImageId(1)), "Scala did not remove it");
    assert_eq!(failures(&scala).len(), 1);

    send(&scala, &app, &[remove_image(1), remove_image(2)]);
    assert!(!app.has_image(ImageId(1)));
    assert!(!app.has_image(ImageId(2)));
    // The node has an image that is gone.
    assert_eq!(size_of(&app, 3), (0.0, 0.0));
    assert!(
        !app.has_image(ImageId(2)),
        "the next frame does not load it"
    );
    assert!(scala.shim.state.borrow().failed_images.is_empty());
    app.end();
}

#[test]
fn an_address_gives_its_image_or_one_event() {
    let (scala, app) = image_app(&[]);
    app.serve(|address| match address {
        "https://example.com/a.png" => Some(PNG.to_vec()),
        "https://example.com/a.svg" => Some(SVG.to_vec()),
        "https://example.com/broken.png" => Some(b"broken".to_vec()),
        _ => None,
    });

    send(
        &scala,
        &app,
        &[add_image(1, uri("https://example.com/a.png")), show(3, 1)],
    );
    assert_eq!(size_of(&app, 3), (40.0, 30.0));
    send(
        &scala,
        &app,
        &[add_image(2, uri("https://example.com/a.svg")), show(3, 2)],
    );
    assert_eq!(size_of(&app, 3), (20.0, 10.0));
    assert_eq!(failures(&scala), []);

    for (id, address) in [
        (3, "https://example.com/broken.png"),
        (4, "https://example.com/missing.png"),
        (5, "not an address"),
        (6, ""),
    ] {
        send(&scala, &app, &[add_image(id, uri(address)), show(3, id)]);
        send(&scala, &app, &[text(2, address)]);
        assert_eq!(size_of(&app, 3), (0.0, 0.0), "{address}");
    }
    let failures = failures(&scala);
    let ids: Vec<u64> = failures.iter().map(|(id, _)| *id).collect();
    assert_eq!(ids, [3, 4, 5, 6]);
    assert!(failures[1].1.contains("404"), "{failures:?}");
    app.end();
}

#[test]
fn images_get_clicks_and_the_focus() {
    let (scala, mut app) = image_app(&[
        add_image(1, png()),
        add_image(2, bytes(ImageFormat::Svg, SVG)),
        show(3, 1),
        show(4, 2),
        listen(3),
        listen(4),
        Command::SetFocusability {
            id: NodeId(3),
            focusability: Focusability::TabStop { index: 0 },
        },
        style_in(
            3,
            StyleState::Focus,
            vec![StyleProperty::Width(length(60.0))],
        ),
    ]);
    assert!(app.click(NodeId(3), Modifiers::none()));
    assert!(app.click(NodeId(4), Modifiers::none()));
    assert_eq!(scala.clicks(), [NodeId(3), NodeId(4)]);

    app.key("tab");
    assert_eq!(scala.shim.drawn_focus(), Some(NodeId(3)));
    assert_eq!(size_of(&app, 3), (60.0, 45.0));
    app.key("enter");
    assert_eq!(scala.clicks(), [NodeId(3), NodeId(4), NodeId(3)]);
    app.end();
}

#[test]
fn an_image_that_gets_the_focus_scrolls_into_view() {
    for kind in [NodeKind::Img, NodeKind::Svg] {
        let (scala, app) = image_app(&[
            add_image(1, bytes(ImageFormat::Svg, SVG)),
            create(10, NodeKind::Div),
            style(
                10,
                vec![
                    StyleProperty::Width(length(100.0)),
                    StyleProperty::Height(length(50.0)),
                    StyleProperty::OverflowY(Overflow::Scroll),
                ],
            ),
            create(11, NodeKind::Div),
            sized(11, 100.0, 300.0),
            create(12, kind),
            sized(12, 20.0, 10.0),
            show(12, 1),
            Command::SetFocusability {
                id: NodeId(12),
                focusability: Focusability::Focusable,
            },
            insert(10, 0, 11),
            insert(10, 1, 12),
            insert(1, 0, 10),
        ]);
        let bottom = |node| {
            let (_, y, _, height) = app.bounds(NodeId(node)).expect("the node shows");
            y + height
        };
        assert!(bottom(12) > bottom(10));

        send(&scala, &app, &[Command::FocusNode { id: NodeId(12) }]);

        assert_eq!(scala.shim.drawn_focus(), Some(NodeId(12)));
        assert_eq!(bottom(12), bottom(10), "{kind:?}");
        app.end();
    }
}

#[test]
fn the_style_of_an_image_does_not_change_its_size() {
    let (scala, app) = image_app(&[add_image(1, png()), show(3, 1)]);
    for &object_fit in crate::protocol::ObjectFit::ALL {
        for &colors in crate::protocol::ImageColors::ALL {
            let style = ImageStyle { object_fit, colors };
            let id = NodeId(3);
            send(&scala, &app, &[Command::SetImageStyle { id, style }]);
            assert_eq!(size_of(&app, 3), (40.0, 30.0));
            assert_eq!(scala.shim.drawn_images(), [1]);
        }
    }
    app.end();
}
