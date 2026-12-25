//! Live conversion and suggestions while the reading is being composed.

use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Duration;

use crate::romaji::Composer;
use crate::system_load::LoadState;
use crate::{Conversion, ConverterApi, english, special, typo};

use super::{
    Composing, KANA_TYPO_MARGIN, MIN_KANA_TYPO_KEYS, Session, explicit_spelling_overrides,
};

const SYMBOL_SUGGESTIONS: usize = 2;
const TYPO_SUGGESTION_BUDGET: Duration = Duration::from_millis(4);
const TYPO_REPLACEMENT_MARGIN: i32 = 1000;

/// How many live requests `auto_low_load` has skipped (logged/exposed by the
/// AQUOS fork's diagnostics so a chosen ZL model never looks silently dead).
static LOW_LOAD_SKIPS: AtomicU64 = AtomicU64::new(0);

/// Whether a live request would be skipped for `options` and `load`.
/// Plain function so the rule is unit-testable without a busy CPU.
fn live_request_skipped(options: &crate::Options, load: LoadState) -> bool {
    options.auto_low_load && load.is_low_load()
}

fn note_low_load_skip() {
    LOW_LOAD_SKIPS.fetch_add(1, Ordering::Relaxed);
}

/// Number of live-request lookups skipped so far by `auto_low_load`.
pub fn live_low_load_skips() -> u64 {
    LOW_LOAD_SKIPS.load(Ordering::Relaxed)
}

/// Resets the skip counter (tests only).
#[cfg(test)]
pub fn reset_live_low_load_skips() {
    LOW_LOAD_SKIPS.store(0, Ordering::Relaxed);
}

#[derive(Clone)]
pub(super) struct LiveConversion {
    pub(super) reading: String,
    pub(super) surface: String,
    last_segment_start_byte: Option<usize>,
}

impl LiveConversion {
    fn from_conversion(reading: String, lattice: &Conversion, refined: Option<&Self>) -> Self {
        let surface = stable_live(refined, &reading, lattice);
        let exact_refinement = refined.filter(|r| r.reading == reading && r.surface == surface);
        let last_segment_start_byte = match exact_refinement {
            Some(r) => r.last_segment_start_byte,
            None => lattice.last_segment_start_byte(&reading),
        };
        Self {
            reading,
            surface,
            last_segment_start_byte,
        }
    }
}

/// A repair shown in live conversion. The original keys remain editable.
pub(super) struct LiveTypo {
    pub(super) prefix_len: usize,
    keys: String,
    pub(super) composer: Composer,
}

impl LiveTypo {
    fn rebuild(&mut self, raw: &str) {
        self.composer.clear();
        self.composer.push_str(&self.keys);
        self.composer.push_str(&raw[self.prefix_len..]);
    }

    pub(super) fn kana(&self) -> String {
        let mut composer = self.composer.clone();
        composer.flush();
        composer.kana().to_owned()
    }
}

impl Composing {
    /// The shown reading and where its last segment starts. A shown typo
    /// repair counts as the reading: deleting a segment accepts the repair
    /// for the text that stays.
    pub(super) fn live_segment_prefix(&self) -> Option<(&str, usize)> {
        if !self.after.is_empty() {
            return None;
        }
        let live = self.live.as_ref()?;
        Some((&live.reading, live.last_segment_start_byte?))
    }

    pub(super) fn kept_live_prefix(
        &self,
        reading: &str,
        start: usize,
        corrected: bool,
    ) -> Option<Self> {
        if start == 0 || (!corrected && self.composer.pending().is_empty()) {
            return Some(self.reading_prefix(reading, start));
        }
        // A correction inside the retained segment may have no raw spelling.
        // Accept the displayed kana in that case.
        self.replay_raw_prefix(&reading[..start])
            .or_else(|| corrected.then(|| self.reading_prefix(reading, start)))
    }

    fn replay_raw_prefix(&self, prefix: &str) -> Option<Self> {
        let mut composer = Composer::new();
        for (i, ch) in self.raw.char_indices() {
            composer.push(ch);
            if composer.pending().is_empty() && composer.kana() == prefix {
                return Some(Self {
                    private: self.private,
                    raw: self.raw[..i + ch.len_utf8()].to_owned(),
                    composer,
                    ..Self::default()
                });
            }
        }
        None
    }

    fn pending_only(&self) -> bool {
        self.before.is_empty()
            && self.after.is_empty()
            && self.composer.kana().is_empty()
            && !self.composer.pending().is_empty()
    }
}

impl Session {
    /// A displayed segment or an unfinished live spelling at the caret.
    pub fn can_delete_segment(&self) -> bool {
        self.conv.is_some()
            || self.comp.live_segment_prefix().is_some()
            || (self.options.live_conversion && self.comp.pending_only())
    }

    pub(super) fn delete_live_segment(&mut self) -> bool {
        if let Some((reading, start)) = self.comp.live_segment_prefix() {
            if let Some(prefix) =
                self.comp
                    .kept_live_prefix(reading, start, self.comp.live_typo.is_some())
            {
                self.comp = prefix;
            }
        } else if self.options.live_conversion && self.comp.pending_only() {
            self.comp.backspace();
        } else {
            // The host must not edit an active composition, even without a cut.
            return self.is_active();
        }
        true
    }

    /// Whether `auto_low_load` is switching live refinement off right now.
    ///
    /// Frontends (SweetIME Lite) show this in their diagnostics instead of
    /// silently starving the selected ZenzLite/Zenz model while the system is
    /// busy.
    pub fn live_blocked_by_low_load(&self) -> bool {
        live_request_skipped(&self.options, crate::system_load::state())
    }

    /// The reading and left context of the live conversion shown now, for
    /// refining it in the background (e.g. with a neural reranker).
    pub fn live_request(&self) -> Option<(String, String)> {
        if self.live_blocked_by_low_load() {
            note_low_load_skip();
            return None;
        }
        let live = self
            .comp
            .live
            .as_ref()
            .filter(|_| !self.comp.live_english)?;
        Some((live.reading.clone(), self.left_context.clone()))
    }

    /// Reading to refine when confirming live conversion. A final pending
    /// `n` becomes ん on confirmation, so the preview may cover less text.
    pub fn live_commit_request(&self) -> Option<(String, String)> {
        let live = self.comp.live.as_ref()?;
        if self.conv.is_some() || self.comp.live_english || !self.options.live_conversion {
            return None;
        }
        let reading = match self.comp.live_composer().pending() {
            _ if self.comp.live_pending => live.reading.clone(),
            "" => live.reading.clone(),
            "n" => self.comp.live_kana(),
            _ => return None,
        };
        Some((reading, self.left_context.clone()))
    }

    /// Apply the winning conversion only while its reading is current.
    /// A segmentation-only update needs no repaint.
    pub fn apply_live_conversion(&mut self, reading: &str, winner: &Conversion) -> bool {
        self.replace_live(reading, || {
            LiveConversion::from_conversion(reading.to_owned(), winner, None)
        })
    }

    /// Reject delayed results from another left context, even for the same reading.
    pub fn apply_live_for(
        &mut self,
        reading: &str,
        left_context: &str,
        winner: &Conversion,
    ) -> bool {
        self.left_context == left_context && self.apply_live_conversion(reading, winner)
    }

    /// Replaces the live conversion with `surface` if `reading` is still what
    /// is being typed. Returns whether the display changed.
    pub fn apply_live(&mut self, reading: &str, surface: &str) -> bool {
        let _punctuation = self.punctuation_scope();
        let Some(live) = &mut self.comp.live else {
            return false;
        };
        if live.reading != reading || self.comp.live_english {
            return false;
        }
        let refined = LiveConversion {
            reading: reading.to_string(),
            surface: surface.to_string(),
            last_segment_start_byte: None,
        };
        let changed = live.surface != surface;
        if changed {
            live.clone_from(&refined);
        }
        self.comp.refined = Some(refined);
        changed
    }

    fn replace_live(&mut self, reading: &str, preview: impl FnOnce() -> LiveConversion) -> bool {
        let _punctuation = self.punctuation_scope();
        let Some(live) = &mut self.comp.live else {
            return false;
        };
        if live.reading != reading || self.comp.live_english {
            return false;
        }
        let refined = preview();
        let changed = live.surface != refined.surface;
        live.last_segment_start_byte = refined.last_segment_start_byte;
        if changed {
            live.surface.clone_from(&refined.surface);
        }
        self.comp.refined = Some(refined);
        changed
    }

    /// Recomputes live conversion and suggestions after a composing edit.
    pub(super) fn refresh(&mut self, conv: &dyn ConverterApi) {
        let restricted = self.is_restricted();
        let limit = self.suggestion_limit.max(1);
        let c = &mut self.comp;
        let previous_typo = c.live_typo.take();
        let prev_live = c.live.take();
        let prev_english = c.live_english;
        let prev_pending = c.live_pending;
        let prev_typo_suggestion = c.typo_suggestion.is_some();
        let prev_suggestions = std::mem::take(&mut c.suggestions);
        c.live_english = false;
        c.live_pending = false;
        // Tab opens the current suggestions as a conversion list. Keep the
        // corrected reading until that list is confirmed or dismissed.
        if self.conv.is_none() {
            c.typo_suggestion = None;
        }
        if c.is_empty() {
            c.literal = false;
            // Deleting わ leaves the w of "wa" here. Kept, it would make the
            // keys of the next reading no longer spell it ("w" + "wr"), so a
            // later Backspace would not reopen its consonant.
            c.raw.clear();
            return;
        }
        if c.literal || self.conv.is_some() {
            return;
        }
        let settled = format!("{}{}", c.before, c.composer.kana());
        let live = self.options.live_conversion
            && !c.live_off
            && c.after.is_empty()
            && !settled.is_empty()
            && !is_plain_interjection(&settled);
        let min_suggest_chars = if self.options.always_show_suggestions {
            1
        } else {
            2
        };
        // Restricted fields (password / private tab) and private mode must
        // never surface learned history or user dictionary predictions.
        let suggest = !restricted
            && self.options.suggestions
            && c.after.is_empty()
            && settled.chars().count() >= min_suggest_chars;
        let unresolved = typo::has_unresolved_romaji(&settled);
        let mut correction = None;
        let mut confident = false;
        let mut preconverted_settled: Option<Conversion> = None;
        let mut precomputed_predictions: Option<Vec<String>> = None;
        let mut preconverted_has_context = false;
        let listed = self.options.english_words && conv.english_words_enabled();
        let words = english::covers_letters(&settled, listed);
        if !c.live_off
            && (suggest || live)
            && c.composer.pending().is_empty()
            && !words
            && let Some(raw) = c.typo_input(&settled)
            && (suggest || unresolved || raw.len() >= MIN_KANA_TYPO_KEYS)
        {
            let outcome = if live && !unresolved && !typo::has_unnatural_kana(&settled) {
                let min_step_cost = if raw.len() <= 16 { 3800 } else { 4800 };
                let live_ctx = self.left_context.as_str();
                let (converted, spans, predictions, applied_ctx) = conv.convert_live_step(
                    &settled,
                    live_ctx,
                    min_step_cost,
                    if suggest { limit } else { 0 },
                    min_suggest_chars,
                );
                preconverted_settled = converted;
                precomputed_predictions = predictions;
                preconverted_has_context = applied_ctx;
                if spans.is_empty() {
                    None
                } else {
                    typo::correct_with_spans(
                        conv,
                        raw,
                        &settled,
                        &spans,
                        1000,
                        TYPO_SUGGESTION_BUDGET,
                    )
                }
            } else {
                typo::correct_with_gain(conv, raw, 1000, TYPO_SUGGESTION_BUDGET)
            };
            if let Some((fix, gain)) = outcome {
                confident = unresolved
                    || (raw.len() >= MIN_KANA_TYPO_KEYS && gain > i64::from(KANA_TYPO_MARGIN));
                correction = Some(fix);
            }
        }
        // Keys that are not romaji ("github", "discord") show as typed. While
        // a typo fix is still possible (few stray letters, more keys to come)
        // keep the conversion, so a fix doesn't flash the keys first.
        // A bundled spelling also counts its pending keys ("github" settles
        // as ぎてゅ until the last "b" resolves).
        let kana = c.kana();
        let all_letters_known = if kana == settled {
            words
        } else {
            english::covers_letters(&kana, listed)
        };
        if self.options.english_words
            && !restricted
            && c.before.is_empty()
            && c.after.is_empty()
            && !all_letters_known
        {
            for (reading, word) in english::split_words(&c.raw, &kana) {
                conv.note_typed_word(&reading, &word);
            }
        }
        let unresolved_kana = typo::has_unresolved_romaji(&kana);
        let english = if live {
            let bundled = (unresolved_kana || c.raw.bytes().any(|b| !b.is_ascii_alphabetic()))
                .then(|| c.bundled_candidates(&kana))
                .flatten()
                .and_then(|candidates| candidates.into_iter().next());
            let mut explicit_spelling = false;
            if bundled.is_none()
                && !words
                && (previous_typo.is_some() || confident)
                && c.raw_spells(&kana)
            {
                let previous = previous_typo.filter(|fix| c.raw.len() >= fix.prefix_len);
                let recheck =
                    (!unresolved && c.composer.pending().is_empty()).then_some(settled.as_str());
                let challenger = if confident { correction.take() } else { None };
                let fix = continue_typo(conv, &c.raw, previous, challenger, recheck);
                explicit_spelling = fix
                    .as_ref()
                    .is_some_and(|fix| explicit_spelling_overrides(conv, &kana, &fix.kana()));
                c.live_typo = fix.filter(|_| !explicit_spelling);
            }
            bundled.or_else(|| {
                if !unresolved_kana
                    || !unresolved
                    || c.live_typo.is_some()
                    || explicit_spelling
                    || (!c.composer.pending().is_empty() && c.typo_input(&settled).is_some())
                {
                    return None;
                }
                c.english(&kana, correction.is_some(), listed)
                    .map(|word| conv.loanword_for(&word).unwrap_or(word))
            })
        } else {
            None
        };
        let mut live_best = None;
        if let Some(text) = english {
            c.live = Some(LiveConversion {
                reading: settled.clone(),
                surface: text,
                last_segment_start_byte: None,
            });
            c.live_english = true;
            if let Some(fix) = correction.filter(|_| suggest) {
                c.suggestions.push(fix.surface.clone());
                c.typo_suggestion = Some(fix);
            }
            return;
        }
        let mut reused_live_and_suggestions = false;
        let mut reused_preconverted_settled = false;
        if live {
            // Lattice only: this runs on every keystroke.
            let (live_settled, live_kana) = match &c.live_typo {
                Some(fix) => (fix.composer.kana(), fix.kana()),
                None => (settled.as_str(), kana),
            };
            // Pending keys that end an English word ("linux" keeps
            // its x pending) convert with it.
            let with_pending = (live_kana != live_settled
                && english::has_spelling_suffix(&live_kana, listed))
            .then(|| conv.convert(&live_kana, &[], 1).into_iter().next())
            .flatten()
            .filter(|r| {
                r.segments
                    .last()
                    .and_then(|s| s.words.last())
                    .is_some_and(|w| {
                        w.reading.bytes().any(|b| b.is_ascii_alphabetic())
                            && english::is_spelling(&w.reading, &w.surface)
                    })
            });
            c.live_pending = with_pending.is_some();
            // When a pending consonant did not change `live_settled` (and no
            // new typo/pending spelling intervened), reuse the previous settled
            // live conversion and suggestions directly.
            // Private mode may have been turned on since the cached result was made.
            let can_reuse = with_pending.is_none()
                && !restricted
                && !c.composer.pending().is_empty()
                && !prev_english
                && !prev_pending
                && !prev_typo_suggestion
                && c.live_typo.is_none()
                && correction.is_none()
                && prev_live
                    .as_ref()
                    .is_some_and(|prev| prev.reading == live_settled);
            if can_reuse {
                c.live = prev_live;
                if suggest && !prev_suggestions.is_empty() {
                    c.suggestions = prev_suggestions;
                    reused_live_and_suggestions = true;
                }
            } else {
                let used_preconverted = c.live_typo.is_none()
                    && !c.live_pending
                    && (preconverted_has_context
                        || self.left_context.is_empty()
                        || conv.has_reranker());
                live_best = with_pending.or_else(|| {
                    if used_preconverted && let Some(conv_settled) = preconverted_settled.take() {
                        reused_preconverted_settled = true;
                        Some(conv_settled)
                    } else if !self.left_context.is_empty() && !conv.has_reranker() {
                        conv.convert_best(live_settled, &[], &self.left_context)
                            .into_iter()
                            .next()
                    } else if !self.left_context.is_empty() {
                        conv.convert_with_suspicious_spans_in_context(
                            live_settled,
                            &self.left_context,
                            i32::MAX,
                        )
                        .0
                    } else {
                        conv.convert(live_settled, &[], 1).into_iter().next()
                    }
                });
                let reading = if c.live_pending {
                    live_kana
                } else {
                    live_settled.to_owned()
                };
                c.live = live_best.as_ref().map(|r| {
                    // A refinement made before private mode may hold learned words.
                    let refined = c.refined.as_ref().filter(|_| !restricted);
                    LiveConversion::from_conversion(reading, r, refined)
                });
            }
        }
        if reused_live_and_suggestions {
            return;
        }
        if suggest
            && self.options.calculator
            && let Some(value) = special::calculator_candidates(&settled).into_iter().next()
        {
            c.suggestions.push(value);
        }
        if suggest {
            let shown = c
                .live
                .as_ref()
                .map_or(settled.as_str(), |live| live.surface.as_str());
            let symbols = special::symbol_candidates(&settled);
            // Without live conversion the plain conversion (シグマ for しぐま)
            // would otherwise lose its slot to the symbols and predictions.
            if c.live.is_none()
                && !symbols.is_empty()
                && let Some(best) = conv.convert(&settled, &[], 1).into_iter().next()
            {
                let surface = best.surface();
                if surface != shown && c.suggestions.len() < limit {
                    c.suggestions.push(surface);
                }
                live_best = Some(best);
            }
            c.suggestions.extend(
                symbols
                    .iter()
                    .copied()
                    .filter(|&symbol| symbol != shown)
                    // Symbol readings include common words (かける, ばつ), so
                    // leave room for predictions; conversion lists all symbols.
                    .take(SYMBOL_SUGGESTIONS.min(limit - c.suggestions.len()))
                    .map(str::to_owned),
            );
            if let Some(fix) = correction.filter(|fix| fix.surface != shown)
                && c.suggestions.len() < limit
            {
                c.suggestions.push(fix.surface.clone());
                c.typo_suggestion = Some(fix);
            }
            let reading = c
                .live
                .as_ref()
                .map_or(settled.as_str(), |live| live.reading.as_str());
            let predicted = if reused_preconverted_settled
                && c.live_typo.is_none()
                && !c.live_pending
                && reading == settled
                && let Some(items) = precomputed_predictions.take()
            {
                items
            } else {
                conv.predict_with_conversion_in_context(
                    reading,
                    limit,
                    live_best.as_ref(),
                    min_suggest_chars,
                    &self.left_context,
                )
            };
            for suggestion in predicted {
                if c.suggestions.len() == limit {
                    break;
                }
                if suggestion != shown && !c.suggestions.contains(&suggestion) {
                    c.suggestions.push(suggestion);
                }
            }
            // When always_show_suggestions is enabled, fall back to lattice
            // conversion alternatives if prefix predictions are sparse or empty,
            // so the suggestion list stays visible for any settled reading.
            if self.options.always_show_suggestions
                && !reading.is_empty()
                && c.suggestions.len() < limit
            {
                for candidate in conv.convert(reading, &[], limit) {
                    let surface = candidate.surface();
                    if surface != shown && !c.suggestions.contains(&surface) {
                        c.suggestions.push(surface);
                        if c.suggestions.len() == limit {
                            break;
                        }
                    }
                }
                if c.suggestions.is_empty() {
                    c.suggestions.push(shown.to_string());
                }
            }
            // When live conversion turns hiragana into kanji, keep the plain
            // hiragana reading available in suggestions so users can pick it directly.
            // Alone it is no prediction: a list that held only the reading
            // switched with the full list on every key of a sentence.
            if !reading.is_empty()
                && !c.suggestions.is_empty()
                && shown != reading
                && !c.suggestions.iter().any(|s| s == reading)
            {
                if c.suggestions.len() >= limit {
                    c.suggestions.pop();
                }
                c.suggestions.push(reading.to_string());
            }
        }
    }
}

fn continue_typo(
    conv: &dyn ConverterApi,
    raw: &str,
    previous: Option<LiveTypo>,
    challenger: Option<typo::Correction>,
    original: Option<&str>,
) -> Option<LiveTypo> {
    let previous = previous.and_then(|mut fix| {
        fix.rebuild(raw);
        // A new suffix can make the original kana reading plausible again.
        // Keep the repair only while it stays clearly better, so a typed
        // reading that reads well again (きょうはあめ after きょうはあ) wins.
        original
            .is_none_or(|reading| {
                let costs = conv.typo_costs(&[fix.kana(), reading.to_string()]);
                costs.len() == 2 && costs[0] + TYPO_REPLACEMENT_MARGIN < costs[1]
            })
            .then_some(fix)
    });
    let challenger = challenger.filter(|next| {
        previous.as_ref().is_none_or(|fix| {
            let reading = fix.kana();
            // More text can clarify an ambiguous repair. Keep the displayed
            // repair unless the new reading is materially better.
            next.reading != reading && {
                let costs = conv.typo_costs(&[next.reading.clone(), reading.clone()]);
                costs.len() == 2 && costs[0] + TYPO_REPLACEMENT_MARGIN < costs[1]
            }
        })
    });
    match challenger {
        Some(next) => {
            let mut fix = LiveTypo {
                prefix_len: raw.len(),
                keys: next.raw,
                composer: Composer::new(),
            };
            fix.rebuild(raw);
            Some(fix)
        }
        None => previous,
    }
}

fn is_plain_interjection(reading: &str) -> bool {
    // Keep standalone reactions intact in live conversion. Space still
    // offers kanji for the same reading.
    let reading = reading.trim_end_matches(['、', '。', '，', '．', '！', '？', '…', 'ー', '～']);
    matches!(
        reading,
        "おお" | "おおっ" | "ああ" | "あっ" | "おっ" | "へえ" | "へぇ" | "うわ" | "うわっ" | "わあ"
    )
}

/// What to show for `reading` while its refined conversion is pending:
/// the lattice result, unless it rewrites text the refined result for an
/// earlier part while a short continuation is still being entered. As
/// more context appears, allow the lattice to revise ambiguous homophones.
/// A complete sentence can keep its refinement across the next sentence.
fn stable_live(refined: Option<&LiveConversion>, reading: &str, lattice: &Conversion) -> String {
    let surface = lattice.surface();
    let Some(r) = refined else { return surface };
    let Some(tail) = reading.strip_prefix(r.reading.as_str()) else {
        return surface;
    };
    if surface.starts_with(&r.surface)
        || (!r.reading.ends_with(['。', '．', '！', '？']) && tail.chars().nth(2).is_some())
    {
        return surface;
    }
    let mut consumed = 0;
    for (i, seg) in lattice.segments.iter().enumerate() {
        if consumed == r.reading.len() {
            let rest: String = lattice.segments[i..]
                .iter()
                .map(|s| s.surface.as_str())
                .collect();
            return format!("{}{rest}", r.surface);
        }
        consumed += seg.reading.len();
    }
    if consumed == r.reading.len() {
        return r.surface.clone();
    }
    surface
}

#[cfg(test)]
mod tests {
    use super::{Conversion, LiveConversion, live_request_skipped, stable_live};
    use crate::Segment;
    use crate::system_load::LoadState;

    #[test]
    fn auto_low_load_skips_live_only_when_enabled_and_loaded() {
        let mut options = crate::Options::default();
        assert!(options.auto_low_load, "auto_low_load is on by default");
        let cpu = LoadState {
            high_cpu: true,
            high_memory: false,
        };
        let mem = LoadState {
            high_cpu: false,
            high_memory: true,
        };
        assert!(live_request_skipped(&options, cpu));
        assert!(live_request_skipped(&options, mem));
        assert!(!live_request_skipped(&options, LoadState::NORMAL));
        options.auto_low_load = false;
        assert!(!live_request_skipped(
            &options,
            LoadState {
                high_cpu: true,
                high_memory: true,
            }
        ));
        let mut session = crate::Session::new();
        session.options.auto_low_load = false;
        assert!(!session.live_blocked_by_low_load());

        let before = super::live_low_load_skips();
        super::note_low_load_skip();
        assert_eq!(super::live_low_load_skips(), before + 1);
        super::reset_live_low_load_skips();
        assert_eq!(super::live_low_load_skips(), 0);
    }

    #[test]
    fn apply_live_updates_only_the_current_reading() {
        let mut s = crate::Session::new();
        s.options.live_conversion = true;
        s.comp.live = Some(LiveConversion {
            reading: "きょう".into(),
            surface: "京".into(),
            last_segment_start_byte: None,
        });
        assert_eq!(s.live_request().map(|(r, _)| r), Some("きょう".into()));
        assert!(!s.apply_live("あした", "明日"));
        assert_eq!(s.comp.live.as_ref().unwrap().surface, "京");
        assert!(s.apply_live("きょう", "今日"));
        assert_eq!(s.comp.live.as_ref().unwrap().surface, "今日");
        // Same surface again: nothing to repaint, but still the refined preview.
        assert!(!s.apply_live("きょう", "今日"));
        assert_eq!(
            s.comp.refined.as_ref().map(|r| r.surface.as_str()),
            Some("今日")
        );
        // A new reading replaces the preview, and a stale result is ignored.
        s.comp.live = Some(LiveConversion {
            reading: "きょうは".into(),
            surface: "今日は".into(),
            last_segment_start_byte: None,
        });
        assert!(!s.apply_live("きょう", "今日"));
        assert_eq!(s.comp.live.as_ref().unwrap().surface, "今日は");
    }

    /// AQUOS fork: composing suggestions pull prefix predictions ordered
    /// learning history > user dictionary > system dictionary, deduplicated,
    /// capped at the session suggestion_limit (desktop 5, AQUOS 12), and
    /// restricted/private fields never surface learned history.
    #[test]
    fn aquos_prefix_predictions_order_learning_user_system_and_limit() {
        use crate::dict::SourceEntry;
        let dir = std::env::temp_dir().join(format!(
            "sweet-ime-aquos-predictions-{}",
            std::process::id()
        ));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let mut entries = vec![SourceEntry {
            reading: "きょう".into(),
            lid: 0,
            rid: 0,
            cost: 1000,
            surface: "今日".into(),
        }];
        let longer = [
            ("きょうかい", "境界"),
            ("きょうしつ", "教室"),
            ("きょうだい", "兄弟"),
            ("きょうと", "京都"),
            ("きょうみ", "興味"),
            ("きょうりょく", "協力"),
            ("きょうそう", "競争"),
            ("きょうよう", "教養"),
            ("きょうちょう", "強調"),
            ("きょうれつ", "強烈"),
            ("きょうかしょ", "教科書"),
            ("きょうぐう", "境遇"),
            ("きょうこ", "強化"),
            ("きょうふ", "恐怖"),
        ];
        for (i, (reading, surface)) in longer.iter().enumerate() {
            entries.push(SourceEntry {
                reading: (*reading).into(),
                lid: 0,
                rid: 0,
                cost: 1200 + i as i16 * 10,
                surface: (*surface).into(),
            });
        }
        let mut bytes = Vec::new();
        crate::dict::build(
            &mut bytes,
            entries,
            &["名詞,一般,*,*,*,*,*".into()],
            &[0i16],
        )
        .unwrap();
        let p = dir.join("tiny.dict");
        std::fs::write(&p, bytes).unwrap();
        let dict = crate::Dictionary::open(&p).unwrap();
        let unk = dict.unknown_id();
        let mut history = crate::UserHistory::new();
        history.learn("きょう", "今日の特別な候補", unk, unk);
        let mut user = crate::UserDictionary::new();
        user.add("きょう", "京様式", "名詞", "").unwrap();
        let conv = crate::Converter::new(dict)
            .with_history(history)
            .with_user_dict(user);

        // Desktop default: 5 suggestions, learning first then user dictionary.
        let default_preds = conv.predict("きょ", crate::DEFAULT_SUGGESTION_LIMIT);
        assert_eq!(default_preds.len(), 5, "{default_preds:?}");
        assert_eq!(default_preds[0], "今日の特別な候補");
        assert_eq!(default_preds[1], "京様式");

        let mut session = crate::Session::new();
        session.options.live_conversion = false;
        session.options.suggestions = true;
        session.suggestion_limit = 12;
        assert!(session.handle(&conv, crate::Key::Char('き')));
        assert!(session.handle(&conv, crate::Key::Char('ょ')));
        let list = session.candidates().expect("suggestion list");
        assert_eq!(list.kind, crate::ListKind::Suggestion);
        assert_eq!(list.items.len(), 12, "{:?}", list.items);
        let learned = list
            .items
            .iter()
            .position(|s| s == "今日の特別な候補")
            .expect("learned prediction first page");
        let user_pos = list
            .items
            .iter()
            .position(|s| s == "京様式")
            .expect("user dictionary prediction");
        let system_pos = list
            .items
            .iter()
            .position(|s| s == "今日")
            .expect("system dictionary prediction");
        assert_eq!(learned, 0, "{:?}", list.items);
        assert!(learned < user_pos && user_pos < system_pos, "{:?}", list.items);
        let unique: std::collections::HashSet<_> = list.items.iter().collect();
        assert_eq!(unique.len(), list.items.len(), "duplicates: {:?}", list.items);
        assert!(list.items.len() > default_preds.len());

        // Cached and fresh scans agree for both limits (5 and 12).
        assert_eq!(conv.predict("きょ", 5), default_preds);
        assert_eq!(conv.predict("きょ", 12).len(), 12);

        // A private field (password / secret tab) suppresses predictions
        // entirely, so learned history and the user dictionary never surface.
        let mut private = crate::Session::new();
        private.options.live_conversion = false;
        private.options.suggestions = true;
        private.suggestion_limit = 12;
        private.private = true;
        private.handle(&conv, crate::Key::Char('き'));
        private.handle(&conv, crate::Key::Char('ょ'));
        assert!(private.candidates().is_none());
        assert!(!private.preedit().text.contains("今日の特別な候補"));

        // Private mode setting also stops predictions from being shown.
        let mut pm = crate::Session::new();
        pm.options.live_conversion = false;
        pm.options.suggestions = true;
        pm.options.private_mode = true;
        pm.suggestion_limit = 12;
        pm.handle(&conv, crate::Key::Char('き'));
        pm.handle(&conv, crate::Key::Char('ょ'));
        assert!(pm.candidates().is_none());

        let _ = std::fs::remove_dir_all(&dir);
    }

    fn conv(segs: &[(&str, &str)]) -> Conversion {
        Conversion {
            segments: segs
                .iter()
                .map(|(r, s)| Segment {
                    reading: r.to_string(),
                    surface: s.to_string(),
                    words: Vec::new(),
                })
                .collect(),
            cost: 0,
        }
    }

    #[test]
    fn segment_offsets_are_reading_bytes_even_for_identical_surfaces() {
        let reading = "きょうは";
        let split = conv(&[("きょう", "今日"), ("は", "は")]);
        let joined = conv(&[(reading, "今日は")]);
        assert_eq!(split.surface(), joined.surface());
        assert_eq!(split.last_segment_start_byte(reading), Some("きょう".len()));
        assert_eq!(joined.last_segment_start_byte(reading), Some(0));
        assert_eq!(split.last_segment_start_byte("きょうも"), None);
    }

    #[test]
    fn keeps_refined_text_while_typing() {
        let r = LiveConversion {
            reading: "きかい".into(),
            surface: "機械".into(),
            last_segment_start_byte: None,
        };
        // The lattice agrees with the refined text: use it.
        assert_eq!(
            stable_live(
                Some(&r),
                "きかいが",
                &conv(&[("きかい", "機械"), ("が", "が")])
            ),
            "機械が"
        );
        // A newly typed particle need not flip the displayed homophone.
        let flip = conv(&[("きかい", "機会"), ("が", "が")]);
        assert_eq!(stable_live(Some(&r), "きかいが", &flip), "機械が");
        // Once the continuation disambiguates the reading, prefer the full lattice.
        let clarified = conv(&[("きかい", "機会"), ("をいかす", "を生かす")]);
        assert_eq!(
            stable_live(Some(&r), "きかいをいかす", &clarified),
            "機会を生かす"
        );
        assert_eq!(
            stable_live(Some(&r), "きかい", &conv(&[("きかい", "機会")])),
            "機械"
        );
        // No segment boundary there: the lattice result.
        let joined = conv(&[("きかいが", "機会が")]);
        assert_eq!(stable_live(Some(&r), "きかいが", &joined), "機会が");
        // A different reading (e.g. after Backspace): the lattice result.
        assert_eq!(
            stable_live(Some(&r), "きか", &conv(&[("きか", "時価")])),
            "時価"
        );
        assert_eq!(
            stable_live(None, "きかい", &conv(&[("きかい", "機会")])),
            "機会"
        );
    }

    /// The dictionary in data/ (full `system.dict` if present, otherwise the
    /// v3 `system-aquos.dict` that CI fetches). Tests skip without one.
    fn context_test_dictionary() -> Option<crate::Dictionary> {
        ["system.dict", "system-aquos.dict"].into_iter().find_map(|name| {
            let path = format!("{}/../../data/{name}", env!("CARGO_MANIFEST_DIR"));
            crate::Dictionary::open(path).ok()
        })
    }

    /// Committed text before the composition changes the prediction list:
    /// both through the context-aware conversion and the て-form BOS state.
    #[test]
    fn left_context_changes_predictions_in_the_session_path() {
        let Some(dict) = context_test_dictionary() else { return; };
        let conv = crate::Converter::new(dict);
        conv.configure(false, false);
        // A homophone rule (天気がいいから + せんたく): with the context the
        // conversion is 洗濯者 and its tail completes; without it there is no
        // candidate for せんたくもの.
        let with_ctx = conv.predict_with_conversion_in_context(
            "せんたくもの",
            12,
            None,
            2,
            "てんきがいいから",
        );
        let without = conv.predict_sentence("せんたくもの", 12);
        assert!(!with_ctx.is_empty(), "{with_ctx:?}");
        assert_ne!(with_ctx, without);
        assert!(with_ctx[0].starts_with("洗濯"), "{with_ctx:?}");
        assert!(without.is_empty(), "{without:?}");
        // A て-form context sets the BOS connection state for completions.
        let te = conv.predict_with_conversion_in_context("くる", 12, None, 2, "たべて");
        let neutral = conv.predict_with_conversion("くる", 12, None, 2);
        assert_ne!(te, neutral);
        assert_eq!(
            conv.predict_with_conversion_in_context("くる", 12, None, 2, ""),
            neutral
        );
        // The session passes set_left_context into the suggestion list.
        let mut session = crate::Session::new();
        session.options.live_conversion = false;
        session.options.suggestions = true;
        session.set_left_context("てんきがいいから");
        for ch in "せんたくもの".chars() {
            assert!(session.handle(&conv, crate::Key::Char(ch)));
        }
        let items = session
            .candidates()
            .map(|list| list.items)
            .unwrap_or_default();
        assert!(!items.is_empty(), "{items:?}");
        assert!(items[0].starts_with("洗濯"), "{items:?}");
    }
}
