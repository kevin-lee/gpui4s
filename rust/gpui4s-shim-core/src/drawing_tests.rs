//! A canvas in a test window: when it asks Scala, and what GPUI paints.

use super::*;
use crate::protocol::{
    ArcDirection, ArcSize, Border, Color, FlexFactor, Fraction, PathStep, RowCount, RowIndex,
    TextAlign,
};

const CANVAS: u64 = 3;
const RED: Color = Color {
    red: 255,
    green: 0,
    blue: 0,
    alpha: 255,
};

fn position(x: f32, y: f32) -> Position {
    Position {
        x: pixels(x),
        y: pixels(y),
    }
}

fn rectangle(x: f32, y: f32, width: f32, height: f32) -> Paint {
    Paint::Rectangle {
        origin: position(x, y),
        width: pixels(width),
        height: pixels(height),
        radius: pixels(0.0),
        background: Some(RED),
        border: None,
    }
}

fn label(content: &str) -> Paint {
    Paint::Text {
        content: content.to_owned(),
        position: position(0.0, 0.0),
        align: TextAlign::Center,
        size: None,
        color: None,
    }
}

fn draw(paints: Vec<Paint>) -> Command {
    Command::SetDrawing {
        id: NodeId(CANVAS),
        paints,
    }
}

/// The window has a column with a canvas of 100 x 50 pixels, 10 pixels from the left and from the top.
fn canvas_app() -> Vec<Command> {
    vec![
        create(1, NodeKind::Div),
        style(1, vec![StyleProperty::PaddingTop(definite(10.0))]),
        create(CANVAS, NodeKind::Canvas),
        style(
            CANVAS,
            vec![
                StyleProperty::Width(length(100.0)),
                StyleProperty::Height(length(50.0)),
                StyleProperty::MarginLeft(length(10.0)),
            ],
        ),
        insert(1, 0, CANVAS),
        open(1, 1),
    ]
}

/// The drawing has the size of the canvas as a text, and a rectangle with half of its width.
fn answer(request: &Event) -> Vec<Command> {
    let Event::CanvasResized { width, height, .. } = request else {
        panic!("not a request for a drawing: {request:?}")
    };
    let (width, height) = (width.value(), height.value());
    vec![draw(vec![
        rectangle(0.0, 0.0, width / 2.0, height),
        label(&format!("{width} x {height}")),
    ])]
}

fn launch(more: Vec<Command>) -> (Scala, TestApp) {
    let mut config = canvas_app();
    config.extend(more);
    let scala = Scala::with_rows(&config, no_reaction, answer);
    let app = TestApp::launch(&scala.shim);
    (scala, app)
}

fn send(scala: &Scala, app: &TestApp, commands: &[Command]) {
    (scala.shim.apply(&encode_commands(commands))).expect("the commands are valid");
    app.update(|cx| scala.shim.after_callback(cx));
}

/// The red rectangles that GPUI painted, as `(x, y, width, height)` in pixels, cut off at their container.
fn red_boxes(app: &TestApp) -> Vec<(f32, f32, f32, f32)> {
    (app.painted_boxes().into_iter())
        .filter(|(_, color)| *color == gpui::Hsla::from(crate::element::color(RED)))
        .map(|(bounds, _)| bounds)
        .collect()
}

#[test]
fn a_canvas_asks_for_its_drawing_in_its_first_frame_and_when_its_size_changes() {
    let (scala, app) = launch(vec![]);
    let requests = || scala.requests.borrow().len();
    assert_eq!(
        *scala.requests.borrow(),
        [Event::CanvasResized {
            node: NodeId(CANVAS),
            width: pixels(100.0),
            height: pixels(50.0),
        }]
    );
    // The first frame has the answer.
    assert_eq!(scala.shim.drawn_texts(), ["100 x 50"]);
    assert_eq!(red_boxes(&app), [(10.0, 10.0, 50.0, 50.0)]);

    app.update(|cx| cx.refresh_windows());
    send(
        &scala,
        &app,
        &[style(1, vec![StyleProperty::PaddingTop(definite(20.0))])],
    );
    assert_eq!(requests(), 1);
    assert_eq!(red_boxes(&app), [(10.0, 20.0, 50.0, 50.0)]);

    send(
        &scala,
        &app,
        &[style(CANVAS, vec![StyleProperty::Width(length(40.0))])],
    );
    assert_eq!(requests(), 2);
    assert_eq!(scala.shim.drawn_texts(), ["40 x 50"]);
    assert_eq!(red_boxes(&app), [(10.0, 20.0, 20.0, 50.0)]);
    app.end();
}

#[test]
fn a_new_drawing_shows_with_no_request() {
    let (scala, app) = launch(vec![]);
    send(
        &scala,
        &app,
        &[draw(vec![rectangle(1.0, 2.0, 3.0, 4.0), label("new")])],
    );
    assert_eq!(scala.requests.borrow().len(), 1);
    assert_eq!(scala.shim.drawn_texts(), ["new"]);
    assert_eq!(red_boxes(&app), [(11.0, 12.0, 3.0, 4.0)]);
    app.end();
}

#[test]
fn an_empty_canvas_asks_for_nothing_until_it_has_a_size() {
    let (scala, app) = launch(vec![style(CANVAS, vec![StyleProperty::Width(length(0.0))])]);
    assert_eq!(scala.requests.borrow().len(), 0);
    send(
        &scala,
        &app,
        &[style(CANVAS, vec![StyleProperty::Width(length(20.0))])],
    );
    assert_eq!(scala.requests.borrow().len(), 1);
    app.end();
}

#[test]
fn a_canvas_with_an_old_id_asks_again() {
    let (scala, app) = launch(vec![]);
    let remove = [
        Command::RemoveChild {
            parent: NodeId(1),
            child: NodeId(CANVAS),
        },
        Command::RemoveNode { id: NodeId(CANVAS) },
    ];
    send(&scala, &app, &remove);
    let again: Vec<Command> = canvas_app().drain(2..5).collect();
    send(&scala, &app, &again);
    assert_eq!(scala.requests.borrow().len(), 2);
    app.end();
}

#[test]
fn nothing_shows_outside_of_the_canvas() {
    let (scala, app) = launch(vec![]);
    send(
        &scala,
        &app,
        &[draw(vec![rectangle(-50.0, -50.0, 1000.0, 1000.0)])],
    );
    assert_eq!(red_boxes(&app), [(10.0, 10.0, 100.0, 50.0)]);
    // The border is outside of the drawing.
    let border =
        |make: fn(AbsoluteLength) -> StyleProperty| make(AbsoluteLength::InPixels(pixels(5.0)));
    send(
        &scala,
        &app,
        &[style(
            CANVAS,
            vec![
                border(StyleProperty::BorderLeftWidth),
                border(StyleProperty::BorderTopWidth),
            ],
        )],
    );
    assert_eq!(
        scala.requests.borrow().last(),
        Some(&Event::CanvasResized {
            node: NodeId(CANVAS),
            width: pixels(95.0),
            height: pixels(45.0),
        })
    );
    app.end();
}

#[test]
fn a_canvas_in_a_row_of_a_virtual_list_draws() {
    let list = vec![
        create(10, NodeKind::VirtualList),
        style(
            10,
            vec![
                StyleProperty::Height(length(40.0)),
                StyleProperty::FlexGrow(FlexFactor::new(1.0).expect("a valid factor")),
            ],
        ),
        create(11, NodeKind::Div),
        Command::RemoveChild {
            parent: NodeId(1),
            child: NodeId(CANVAS),
        },
        insert(11, 0, CANVAS),
        insert(10, 0, 11),
        Command::SetRows {
            id: NodeId(10),
            count: RowCount::new(1).expect("a valid count"),
            height: AbsoluteLength::InPixels(pixels(60.0)),
            indexes: vec![RowIndex::new(0).expect("a valid index")],
        },
        insert(1, 0, 10),
    ];
    let (scala, app) = launch(list);
    assert_eq!(scala.shim.drawn_texts(), ["100 x 50"]);
    app.end();
}

/// A size and a text of a person can give each number, also a very large one.
#[test]
fn no_drawing_ends_the_process() {
    let (scala, app) = launch(vec![]);
    let numbers = [0.0, -1.0, 1.0, 1e-30, 1e6, 1e20, f32::MAX, f32::MIN];
    for a in numbers {
        for b in numbers {
            let (end, control) = (position(a, b), position(b, a));
            let arc = |size, direction| PathStep::ArcTo {
                end,
                radius: pixels(b),
                size,
                direction,
            };
            let paths = [
                vec![],
                vec![PathStep::Close],
                vec![PathStep::MoveTo(end)],
                vec![
                    PathStep::LineTo(end),
                    PathStep::Close,
                    PathStep::LineTo(control),
                ],
                vec![PathStep::Close, PathStep::Close, PathStep::MoveTo(end)],
                vec![PathStep::CurveTo { end, control }],
                vec![PathStep::CubicTo {
                    end,
                    first_control: control,
                    second_control: end,
                }],
                vec![arc(ArcSize::Small, ArcDirection::Clockwise)],
                vec![
                    PathStep::MoveTo(end),
                    arc(ArcSize::Large, ArcDirection::Counterclockwise),
                    PathStep::Close,
                ],
            ];
            let mut paints: Vec<Paint> = (paths.into_iter())
                .flat_map(|path| {
                    [
                        Paint::Fill {
                            path: path.clone(),
                            color: RED,
                        },
                        Paint::Stroke {
                            path,
                            width: pixels(a),
                            color: RED,
                        },
                    ]
                })
                .collect();
            paints.push(Paint::Rectangle {
                origin: end,
                width: pixels(a),
                height: pixels(b),
                radius: pixels(a),
                background: Some(RED),
                border: Some(Border {
                    width: pixels(b),
                    color: RED,
                }),
            });
            for (content, align) in ["", "a\nb\r", "한글"].iter().zip(TextAlign::ALL) {
                paints.push(Paint::Text {
                    content: (*content).to_owned(),
                    position: end,
                    align: *align,
                    size: Some(AbsoluteLength::InPixels(pixels(a.clamp(-10.0, 1000.0)))),
                    color: Some(RED),
                });
            }
            send(&scala, &app, &[draw(paints)]);
        }
    }
    send(&scala, &app, &[draw(vec![label("alive")])]);
    assert_eq!(scala.shim.drawn_texts(), ["alive"]);
    app.end();
}

fn fraction(value: f32) -> Length {
    Length::Definite(DefiniteLength::Relative(
        Fraction::new(value).expect("a valid fraction"),
    ))
}

/// A drawing with 2 paths that have a step of each kind, a rectangle and a text.
fn answer_with_paths(_request: &Event) -> Vec<Command> {
    vec![draw(paths_to(5.0))]
}

fn paths_to(far: f32) -> Vec<Paint> {
    let (end, control) = (position(far, far), position(-far, far / 2.0));
    let path = vec![
        PathStep::LineTo(end),
        PathStep::CurveTo {
            end: control,
            control: end,
        },
        PathStep::ArcTo {
            end,
            radius: pixels(far),
            size: ArcSize::Small,
            direction: ArcDirection::Clockwise,
        },
        PathStep::CubicTo {
            end: control,
            first_control: end,
            second_control: control,
        },
        PathStep::Close,
    ];
    vec![
        Paint::Fill {
            path: path.clone(),
            color: RED,
        },
        Paint::Stroke {
            path,
            width: pixels(2.0),
            color: RED,
        },
        rectangle(0.0, 0.0, 5.0, 5.0),
        label("drawn"),
    ]
}

/// GPUI adds and multiplies the lengths of a style, and a very large one then becomes infinite. The canvas
/// has no place in the window then, so it is like an empty canvas.
#[test]
fn a_canvas_with_no_finite_place_or_size_shows_nothing_and_asks_for_nothing() {
    let border =
        |value: f32| StyleProperty::BorderTopWidth(AbsoluteLength::InPixels(pixels(value)));
    let cases = [
        (CANVAS, StyleProperty::MarginTop(length(f32::MAX))),
        (CANVAS, StyleProperty::MarginTop(length(f32::MIN))),
        (CANVAS, StyleProperty::MarginTop(fraction(f32::MAX))),
        (CANVAS, StyleProperty::MarginLeft(length(f32::MAX))),
        (CANVAS, StyleProperty::MarginLeft(length(f32::MIN))),
        (CANVAS, border(f32::MAX)),
        (1, StyleProperty::PaddingTop(definite(f32::MAX))),
        (CANVAS, StyleProperty::Height(length(f32::MAX))),
        (CANVAS, StyleProperty::Width(fraction(f32::MAX))),
    ];
    for (node, property) in cases {
        let scala = Scala::with_rows(&canvas_app(), no_reaction, answer_with_paths);
        let app = TestApp::launch(&scala.shim);
        let requests = || scala.requests.borrow().len();
        assert_eq!(scala.shim.drawn_texts(), ["drawn"], "{property:?}");
        assert_eq!(requests(), 1, "{property:?}");

        send(&scala, &app, &[style(node, vec![property])]);
        for _frame in 0..3 {
            app.update(|cx| cx.refresh_windows());
        }
        assert_eq!(requests(), 1, "{property:?}");
        assert!(scala.shim.drawn_texts().is_empty(), "{property:?}");
        assert!(red_boxes(&app).is_empty(), "{property:?}");
        app.end();
    }
}

/// GPUI can add an offset after the layout, so each of the 4 numbers can be the only one that is not finite.
#[test]
fn bounds_are_finite_only_when_each_number_is() {
    let bounds = |[x, y, width, height]: [f32; 4]| gpui::Bounds {
        origin: gpui::point(gpui::px(x), gpui::px(y)),
        size: gpui::size(gpui::px(width), gpui::px(height)),
    };
    let numbers = [f32::MAX, f32::MIN, 0.0, 1.0];
    assert!(crate::drawing::is_finite(bounds(numbers)));
    for index in 0..numbers.len() {
        for value in [f32::INFINITY, f32::NEG_INFINITY, f32::NAN] {
            let mut changed = numbers;
            changed[index] = value;
            assert!(
                !crate::drawing::is_finite(bounds(changed)),
                "{index} {value}"
            );
        }
    }
}

#[test]
fn a_canvas_shows_again_when_its_place_is_finite_again() {
    let (scala, app) = launch(vec![]);
    let margin = |value: f32| style(CANVAS, vec![StyleProperty::MarginLeft(length(value))]);
    send(&scala, &app, &[margin(f32::MAX)]);
    assert!(red_boxes(&app).is_empty());
    send(&scala, &app, &[margin(20.0)]);
    assert_eq!(scala.shim.drawn_texts(), ["100 x 50"]);
    assert_eq!(red_boxes(&app), [(20.0, 10.0, 50.0, 50.0)]);
    app.end();
}

/// The numbers of the place are finite here, but very large.
#[test]
fn a_canvas_far_away_does_not_end_the_process() {
    let mut far = vec![];
    for value in [1e6_f32, 1e10, 1e19, 1e20, 1e30, 1e37] {
        far.extend([value, -value]);
    }
    for margin in far {
        let scala = Scala::with_rows(&canvas_app(), no_reaction, answer_with_paths);
        let app = TestApp::launch(&scala.shim);
        let properties = vec![
            StyleProperty::MarginTop(length(margin)),
            StyleProperty::Height(length(margin.abs())),
            StyleProperty::FlexShrink(FlexFactor::new(0.0).expect("a valid factor")),
        ];
        send(&scala, &app, &[style(CANVAS, properties)]);
        for far in [5.0, 1e6, f32::MAX] {
            send(&scala, &app, &[draw(paths_to(far))]);
            assert_eq!(scala.shim.drawn_texts(), ["drawn"], "{margin} {far}");
        }
        app.end();
    }
}
