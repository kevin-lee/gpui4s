//! Moves the values of a style over time, with no call to Scala: the transitions and the animations.
//!
//! The tree has only the values that Scala gave. [`Motions`] keeps when a movement started, and calculates
//! the style of a node for one frame. While a value moves, the window draws each frame.

use std::borrow::Cow;
use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::time::Duration;

use crate::protocol::{
    AbsoluteLength, Animation, Color, DefiniteLength, Easing, Fraction, Length, Millis, NodeId,
    Opacity, Pixels, Rems, Repeat, StyleProperty, Transition,
};
use crate::tree::{Frame, RetainedTree, StyleTable};

/// The movements of the nodes of a window. A time is the time since the window opened.
#[derive(Default)]
pub(crate) struct Motions {
    nodes: HashMap<NodeId, Motion>,
    now: Duration,
    /// The person wants no movement, so each value has its last value at once.
    is_reduced: bool,
    /// A value of this frame moves, so the window needs one more frame.
    is_moving: bool,
}

#[derive(Default)]
struct Motion {
    /// The style that the node had in the last frame, while it has a transition.
    target: Option<StyleTable>,
    /// The properties that move to a new value.
    changes: BTreeMap<u8, Change>,
    animation: Option<Running>,
}

struct Change {
    from: StyleProperty,
    to: StyleProperty,
    start: Duration,
    transition: Transition,
}

struct Running {
    animation: Animation,
    from: StyleTable,
    to: StyleTable,
    start: Duration,
}

impl Motions {
    /// Call it at the start of a frame.
    pub fn start_frame(&mut self, now: Duration, is_reduced: bool) {
        self.now = now;
        self.is_reduced = is_reduced;
    }

    /// If a value moves since the last call.
    pub fn take_moving(&mut self) -> bool {
        std::mem::take(&mut self.is_moving)
    }

    /// Forgets the nodes that are gone.
    pub fn retain(&mut self, tree: &RetainedTree) {
        self.nodes.retain(|id, _| tree.node(*id).is_some());
    }

    /// The base style of a node in this frame.
    pub fn style<'a>(&mut self, id: NodeId, frame: &'a Frame) -> Cow<'a, StyleTable> {
        let target = &frame.styles.base;
        if frame.transition.is_none() && frame.animation.is_none() {
            if !self.nodes.is_empty() {
                self.nodes.remove(&id);
            }
            return Cow::Borrowed(target);
        }
        let motion = self.nodes.entry(id).or_default();
        let mut shown = target.clone();
        motion.change(target, frame.transition, self.now, self.is_reduced);
        self.is_moving |= motion.show_changes(self.now, &mut shown);
        self.is_moving |= motion.show_animation(
            frame.animation.as_ref(),
            self.now,
            self.is_reduced,
            &mut shown,
        );
        Cow::Owned(shown)
    }
}

impl Motion {
    /// Starts a movement for each property that has a new value.
    fn change(
        &mut self,
        target: &StyleTable,
        transition: Option<Transition>,
        now: Duration,
        is_reduced: bool,
    ) {
        let Some(transition) = transition else {
            self.target = None;
            self.changes.clear();
            return;
        };
        if is_reduced {
            self.changes.clear();
        }
        // In the first frame of a node, no value is a change.
        let previous = match &self.target {
            Some(previous) if previous == target => return,
            Some(_) => self.target.replace(target.clone()),
            None => {
                self.target = Some(target.clone());
                None
            }
        };
        let Some(previous) = previous.filter(|_| !is_reduced) else {
            return;
        };
        for code in codes(&previous, target) {
            let (old, new) = (previous.get(&code).copied(), target.get(&code).copied());
            if old == new {
                continue;
            }
            // A value that moves goes on from where it is now.
            let shown = match self.changes.remove(&code) {
                Some(change) => change.at(now).or(old),
                None => old,
            };
            let from = shown.or_else(|| new.and_then(absent));
            let to = new.or_else(|| from.and_then(absent));
            if let (Some(from), Some(to)) = (from, to)
                && blend(from, to, 0.0).is_some()
            {
                self.changes.insert(
                    code,
                    Change {
                        from,
                        to,
                        start: now,
                        transition,
                    },
                );
            }
        }
    }

    /// Puts the values that move into the style. `true` means that one of them did not arrive.
    fn show_changes(&mut self, now: Duration, shown: &mut StyleTable) -> bool {
        self.changes.retain(|code, change| {
            let is_moving = change.progress(now) < 1.0;
            if let Some(value) = change.at(now).filter(|_| is_moving) {
                shown.insert(*code, value);
            }
            is_moving
        });
        !self.changes.is_empty()
    }

    /// Puts the values of the animation into the style. `true` means that it did not end.
    fn show_animation(
        &mut self,
        animation: Option<&Animation>,
        now: Duration,
        is_reduced: bool,
        shown: &mut StyleTable,
    ) -> bool {
        let Some(animation) = animation else {
            self.animation = None;
            return false;
        };
        let table = |properties: &[StyleProperty]| {
            (properties.iter())
                .map(|property| (property.name().code(), *property))
                .collect::<StyleTable>()
        };
        let running = match self.animation.take() {
            Some(running) if running.animation == *animation => running,
            Some(_) | None => Running {
                from: table(&animation.from),
                to: table(&animation.to),
                animation: animation.clone(),
                start: now,
            },
        };
        let (progress, is_moving) = running.progress(now, is_reduced);
        for code in codes(&running.from, &running.to) {
            // A value that only one side has moves from or to the value of the style.
            let start = running.from.get(&code).copied();
            let end = running.to.get(&code).copied();
            let base = shown.get(&code).copied();
            let start = (start.or(base)).or_else(|| end.and_then(absent));
            let end = (end.or(base)).or_else(|| start.and_then(absent));
            if let (Some(start), Some(end)) = (start, end) {
                shown.insert(code, blend(start, end, progress).unwrap_or(end));
            }
        }
        self.animation = Some(running);
        is_moving
    }
}

impl Change {
    fn progress(&self, now: Duration) -> f64 {
        rounds(now.saturating_sub(self.start), self.transition.duration)
    }

    fn at(&self, now: Duration) -> Option<StyleProperty> {
        let progress = self.progress(now).min(1.0) as f32;
        blend(self.from, self.to, ease(self.transition.easing, progress))
    }
}

impl Running {
    /// The place between the start and the end, and if it changes with the time.
    fn progress(&self, now: Duration, is_reduced: bool) -> (f32, bool) {
        let Animation {
            duration,
            easing,
            repeat,
            ..
        } = self.animation;
        let rounds = rounds(now.saturating_sub(self.start), duration);
        let (place, is_moving) = match repeat {
            Repeat::Once => (rounds.min(1.0), rounds < 1.0),
            Repeat::Loop | Repeat::Alternate if duration.value() == 0 => (1.0, false),
            Repeat::Loop => (rounds.fract(), true),
            // From 0 to 1 and back to 0 in 2 rounds.
            Repeat::Alternate => (1.0 - (rounds % 2.0 - 1.0).abs(), true),
        };
        match repeat {
            Repeat::Once if is_reduced => (1.0, false),
            // A person sees the style of the start, as with an animation of GPUI.
            Repeat::Loop | Repeat::Alternate if is_reduced => (0.0, false),
            Repeat::Once | Repeat::Loop | Repeat::Alternate => {
                (ease(easing, place as f32), is_moving)
            }
        }
    }
}

/// How many times `duration` is in `time`.
fn rounds(time: Duration, duration: Millis) -> f64 {
    match duration.value() {
        0 => 1.0,
        millis => time.as_secs_f64() * 1000.0 / f64::from(millis),
    }
}

fn ease(easing: Easing, progress: f32) -> f32 {
    let rest = 1.0 - progress;
    match easing {
        Easing::Linear => progress,
        Easing::EaseIn => progress.powi(3),
        Easing::EaseOut => 1.0 - rest.powi(3),
        Easing::EaseInOut if progress < 0.5 => 4.0 * progress.powi(3),
        Easing::EaseInOut => 1.0 - 4.0 * rest.powi(3),
    }
}

fn codes(left: &StyleTable, right: &StyleTable) -> BTreeSet<u8> {
    left.keys().chain(right.keys()).copied().collect()
}

fn number(from: f32, to: f32, progress: f32) -> f32 {
    from * (1.0 - progress) + to * progress
}

/// A value between 2 values. `None` means that there is nothing between them.
trait Blend: Sized {
    fn blend(self, to: Self, progress: f32) -> Option<Self>;
}

impl Blend for AbsoluteLength {
    fn blend(self, to: Self, progress: f32) -> Option<Self> {
        match (self, to) {
            (Self::InPixels(from), Self::InPixels(to)) => {
                Pixels::new(number(from.value(), to.value(), progress)).map(Self::InPixels)
            }
            (Self::InRems(from), Self::InRems(to)) => {
                Rems::new(number(from.value(), to.value(), progress)).map(Self::InRems)
            }
            (Self::InPixels(_), Self::InRems(_)) | (Self::InRems(_), Self::InPixels(_)) => None,
        }
    }
}

impl Blend for DefiniteLength {
    fn blend(self, to: Self, progress: f32) -> Option<Self> {
        match (self, to) {
            (Self::Absolute(from), Self::Absolute(to)) => {
                from.blend(to, progress).map(Self::Absolute)
            }
            (Self::Relative(from), Self::Relative(to)) => {
                Fraction::new(number(from.value(), to.value(), progress)).map(Self::Relative)
            }
            (Self::Absolute(_), Self::Relative(_)) | (Self::Relative(_), Self::Absolute(_)) => None,
        }
    }
}

impl Blend for Length {
    fn blend(self, to: Self, progress: f32) -> Option<Self> {
        match (self, to) {
            (Self::Definite(from), Self::Definite(to)) => {
                from.blend(to, progress).map(Self::Definite)
            }
            (Self::Auto, _) | (_, Self::Auto) => None,
        }
    }
}

impl Blend for Opacity {
    fn blend(self, to: Self, progress: f32) -> Option<Self> {
        Opacity::new(number(self.value(), to.value(), progress).clamp(0.0, 1.0))
    }
}

impl Blend for Color {
    /// A channel counts as much as its color is opaque. So a transparent color gives no color to the values
    /// between.
    fn blend(self, to: Self, progress: f32) -> Option<Self> {
        let alpha = number(f32::from(self.alpha), f32::from(to.alpha), progress);
        let channel = |start: u8, end: u8| {
            let start = f32::from(start) * f32::from(self.alpha);
            let end = f32::from(end) * f32::from(to.alpha);
            // The conversion to `u8` keeps the number in its range.
            (number(start, end, progress) / alpha).round() as u8
        };
        Some(if alpha > 0.0 {
            Color {
                red: channel(self.red, to.red),
                green: channel(self.green, to.green),
                blue: channel(self.blue, to.blue),
                alpha: alpha.round() as u8,
            }
        } else {
            to
        })
    }
}

/// The value that looks the same as a missing one, in the unit of a given value.
trait Absent: Sized {
    fn absent(self) -> Option<Self>;
}

impl Absent for AbsoluteLength {
    fn absent(self) -> Option<Self> {
        match self {
            Self::InPixels(_) => Some(Self::InPixels(Pixels::ZERO)),
            Self::InRems(_) => Rems::new(0.0).map(Self::InRems),
        }
    }
}

impl Absent for DefiniteLength {
    fn absent(self) -> Option<Self> {
        match self {
            Self::Absolute(length) => length.absent().map(Self::Absolute),
            Self::Relative(_) => Fraction::new(0.0).map(Self::Relative),
        }
    }
}

impl Absent for Length {
    fn absent(self) -> Option<Self> {
        match self {
            Self::Definite(length) => length.absent().map(Self::Definite),
            Self::Auto => None,
        }
    }
}

impl Absent for Opacity {
    fn absent(self) -> Option<Self> {
        Opacity::new(1.0)
    }
}

impl Absent for Color {
    fn absent(self) -> Option<Self> {
        Some(Color { alpha: 0, ..self })
    }
}

/// Makes the 2 functions from the list of the properties that can move. A property after `no value` has no
/// value that looks like a missing one, for example a width, because the layout calculates it then.
macro_rules! moving_properties {
    (absent: $($name:ident)*; no value: $($other:ident)*;) => {
        /// The value of a property between 2 values. `None` means that it jumps from one to the other.
        fn blend(from: StyleProperty, to: StyleProperty, progress: f32) -> Option<StyleProperty> {
            match (from, to) {
                $((StyleProperty::$name(from), StyleProperty::$name(to)) => {
                    from.blend(to, progress).map(StyleProperty::$name)
                })*
                $((StyleProperty::$other(from), StyleProperty::$other(to)) => {
                    from.blend(to, progress).map(StyleProperty::$other)
                })*
                _ => None,
            }
        }

        fn absent(property: StyleProperty) -> Option<StyleProperty> {
            match property {
                $(StyleProperty::$name(value) => value.absent().map(StyleProperty::$name),)*
                _ => None,
            }
        }
    };
}

moving_properties! {
    absent:
        PaddingTop PaddingRight PaddingBottom PaddingLeft
        MarginTop MarginRight MarginBottom MarginLeft
        ColumnGap RowGap
        BorderTopWidth BorderRightWidth BorderBottomWidth BorderLeftWidth
        TopLeftRadius TopRightRadius BottomRightRadius BottomLeftRadius
        Background BorderColor Opacity;
    no value:
        FlexBasis Width Height MinWidth MinHeight MaxWidth MaxHeight TextColor TextSize;
}

#[cfg(test)]
#[path = "motion_tests.rs"]
mod tests;
