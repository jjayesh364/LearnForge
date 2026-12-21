import { useState } from 'react';
import {
  BookOpen,
  Check,
  Code2,
  HelpCircle,
  Lock,
  Play,
  RotateCcw,
  Terminal,
} from 'lucide-react';
import { BalancedTreeLineArt } from '../components/EditorialArtwork';
import { AVL_STARTER_JAVA, CS301_CHAPTERS } from '../data/conceptData';

export function CourseWorkspaceScreen() {
  const [selectedChapter, setSelectedChapter] = useState(3);
  const [tab, setTab] = useState<'material' | 'quiz' | 'coding'>('coding');
  const [quizChoice, setQuizChoice] = useState(0);
  const [code, setCode] = useState(AVL_STARTER_JAVA);
  const [evalMode, setEvalMode] = useState<'PASSED' | 'WRONG_ANSWER'>('PASSED');

  const activeChapter =
    CS301_CHAPTERS.find((c) => c.number === selectedChapter) ?? CS301_CHAPTERS[2];

  return (
    <div className="space-y-6">
      {/* Course Intro & Chapter Progression Bar */}
      <section className="bg-sand p-6">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="max-w-2xl">
            <p className="font-mono text-[11px] font-semibold uppercase tracking-wider text-lavender-deep">
              CS-301 · Editorial Course Studio · Dr. Kavita Iyer
            </p>
            <h1 className="mt-1 font-display text-2xl font-bold tracking-[-0.02em] text-charcoal sm:text-3xl">
              Data Structures and Algorithms
            </h1>
            <p className="mt-1.5 text-xs leading-relaxed text-charcoal-muted">
              Structured chapter monographs paired with verified conceptual quizzes and isolated Java
              21 coding laboratory assessments.
            </p>
          </div>

          <div className="bg-cream px-4 py-3 text-right">
            <p className="font-mono text-[10px] uppercase tracking-wider text-charcoal-subtle">
              Chapters Cleared
            </p>
            <p className="font-display text-lg font-bold text-charcoal tabular-nums">
              2 / 5 Chapters
            </p>
          </div>
        </div>

        {/* Chapter Timeline Strip */}
        <nav aria-label="Course chapters" className="mt-5 grid gap-2.5 sm:grid-cols-5">
          {CS301_CHAPTERS.map((ch) => {
            const isSelected = ch.number === selectedChapter;
            return (
              <button
                key={ch.number}
                type="button"
                disabled={ch.status === 'LOCKED'}
                onClick={() => setSelectedChapter(ch.number)}
                className={`relative border p-3 text-left transition-colors ${
                  ch.status === 'LOCKED'
                    ? 'cursor-not-allowed border-sand-strong/60 bg-sand-soft/70 opacity-75'
                    : isSelected
                      ? 'border-charcoal bg-cream ring-1 ring-charcoal'
                      : 'border-sand-line bg-cream hover:bg-sand-soft'
                }`}
              >
                <div className="flex items-center justify-between font-mono text-[10px]">
                  <span className="font-bold text-charcoal">CH. 0{ch.number}</span>
                  {ch.status === 'DONE' ? (
                    <span className="flex h-4 w-4 items-center justify-center rounded-full bg-mustard text-charcoal">
                      <Check className="h-2.5 w-2.5 stroke-[3]" aria-hidden="true" />
                    </span>
                  ) : ch.status === 'LOCKED' ? (
                    <Lock className="h-3.5 w-3.5 text-charcoal-subtle" aria-hidden="true" />
                  ) : (
                    <span className="bg-lavender px-1.5 py-0.5 text-[9px] font-bold text-cream">
                      ACTIVE
                    </span>
                  )}
                </div>
                <p className="mt-1.5 line-clamp-1 font-display text-xs font-bold text-charcoal">
                  {ch.title}
                </p>
              </button>
            );
          })}
        </nav>

        {/* Explicit Dual-Gate Rule Banner */}
        <div className="mt-4 flex flex-wrap items-center justify-between gap-3 border-l-4 border-lavender bg-cream px-4 py-3 text-xs">
          <p className="text-charcoal">
            <strong>Progression Gate Rule:</strong> A student must pass <u>BOTH</u> the{' '}
            <strong>1. Chapter Quiz</strong> (≥ 75%) and <strong>2. Java Coding Test</strong> (≥
            70%) before Chapter {activeChapter.number + 1} unlocks.
          </p>
          <div className="flex flex-wrap gap-2 font-mono text-[11px]">
            <span className="bg-lavender px-2.5 py-1 font-semibold text-cream">
              Quiz: {activeChapter.quizStatus}
            </span>
            <span className="bg-mustard px-2.5 py-1 font-semibold text-charcoal">
              Coding: {activeChapter.codingStatus}
            </span>
          </div>
        </div>
      </section>

      {/* Studio Mode Tabs */}
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-sand-line pb-2">
        <div className="flex flex-wrap gap-2" role="tablist" aria-label="Course studio tabs">
          <button
            type="button"
            role="tab"
            aria-selected={tab === 'material'}
            onClick={() => setTab('material')}
            className={`inline-flex items-center gap-2 px-4 py-2 text-xs font-semibold ${
              tab === 'material'
                ? 'bg-charcoal text-cream'
                : 'bg-sand text-charcoal-muted hover:text-charcoal'
            }`}
          >
            <BookOpen className="h-3.5 w-3.5" aria-hidden="true" />
            Learning Materials
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={tab === 'quiz'}
            onClick={() => setTab('quiz')}
            className={`inline-flex items-center gap-2 px-4 py-2 text-xs font-semibold ${
              tab === 'quiz'
                ? 'bg-charcoal text-cream'
                : 'bg-sand text-charcoal-muted hover:text-charcoal'
            }`}
          >
            <HelpCircle className="h-3.5 w-3.5" aria-hidden="true" />
            Chapter Quiz (88% Passed)
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={tab === 'coding'}
            onClick={() => setTab('coding')}
            className={`inline-flex items-center gap-2 px-4 py-2 text-xs font-semibold ${
              tab === 'coding'
                ? 'bg-charcoal text-cream'
                : 'bg-sand text-charcoal-muted hover:text-charcoal'
            }`}
          >
            <Code2 className="h-3.5 w-3.5" aria-hidden="true" />
            Java Coding Assessment
          </button>
        </div>

        <span className="font-mono text-[11px] text-charcoal-subtle">
          Design Demonstration · Execution Simulated
        </span>
      </div>

      {/* Mode Panels */}
      {tab === 'material' ? (
        <article className="grid gap-8 border border-sand-line bg-sand-soft p-6 sm:p-8 lg:grid-cols-12">
          <div className="space-y-4 lg:col-span-8">
            <span className="bg-mustard px-2.5 py-1 font-mono text-[10px] font-bold text-charcoal">
              CHAPTER 0{activeChapter.number} STUDY READING
            </span>
            <h2 className="font-display text-2xl font-bold text-charcoal">{activeChapter.title}</h2>
            <p className="text-sm leading-relaxed text-charcoal-muted">
              An AVL tree enforces that at every node <code className="font-mono text-xs">v</code>,
              the heights of left and right subtrees differ by at most 1. This guarantees worst-case{' '}
              <code className="font-mono text-xs">O(log n)</code> lookup, insertion, and deletion.
            </p>
            <div className="border-l-4 border-lavender bg-cream p-4 text-xs text-charcoal">
              <strong>Invariant Check:</strong> When inserting creates balance factor +2 with a
              right-heavy left child, apply Left-Right (LR) double rotation.
            </div>
          </div>
          <div className="flex flex-col items-center justify-center bg-cream p-6 lg:col-span-4">
            <BalancedTreeLineArt />
            <p className="mt-2 font-mono text-[11px] text-charcoal-subtle">
              Balanced AVL Height Invariant
            </p>
          </div>
        </article>
      ) : tab === 'quiz' ? (
        <section className="mx-auto max-w-2xl border border-sand-line bg-sand-soft p-6">
          <div className="flex items-center justify-between border-b border-sand-line pb-3">
            <h2 className="font-display text-xl font-bold text-charcoal">
              Chapter 3 Quiz · Question 4 of 5
            </h2>
            <span className="bg-lavender px-2.5 py-1 font-mono text-[11px] font-semibold text-cream">
              PASSED · 88% (Min 75%)
            </span>
          </div>
          <p className="mt-4 text-sm font-semibold text-charcoal">
            What is the maximum number of rotations needed to rebalance an AVL tree immediately
            after a single insertion?
          </p>
          <div className="mt-4 space-y-2.5 text-xs">
            {[
              'At most one single or double rotation (O(1) structural repairs)',
              'O(log n) cascading rotations up to the root',
              'Up to n/2 pointer rotations across the spine',
            ].map((opt, idx) => (
              <button
                key={opt}
                type="button"
                onClick={() => setQuizChoice(idx)}
                className={`block w-full border p-3.5 text-left font-medium ${
                  quizChoice === idx
                    ? idx === 0
                      ? 'border-charcoal bg-mustard-tint font-semibold text-charcoal'
                      : 'border-terracotta-border bg-terracotta-tint text-terracotta'
                    : 'border-sand-line bg-cream text-charcoal-muted hover:bg-sand'
                }`}
              >
                {opt}
              </button>
            ))}
          </div>
        </section>
      ) : (
        /* Split Coding Assessment Studio */
        <div className="grid gap-6 lg:grid-cols-12">
          {/* Left: Problem Statement, Sample I/O & Test Feedback */}
          <section className="space-y-5 border border-sand-line bg-sand-soft p-5 lg:col-span-5">
            <div>
              <div className="flex items-center justify-between font-mono text-[11px] text-charcoal-subtle">
                <span>PROBLEM · AVL-PREORDER</span>
                <span>1000 MS · 256 MB</span>
              </div>
              <h2 className="mt-1 font-display text-xl font-bold text-charcoal">
                Balanced AVL Preorder Serializer
              </h2>
              <p className="mt-2 text-xs leading-relaxed text-charcoal-muted">
                Read <code className="font-mono text-charcoal">N</code> integers, insert each key
                into an initially empty AVL tree using standard rotations, and output its preorder
                traversal separated by spaces.
              </p>
            </div>

            <div className="bg-sand p-4 font-mono text-[11px]">
              <p className="font-semibold text-charcoal">Sample Input</p>
              <pre className="mt-1 text-charcoal-muted">5{'\n'}10 20 30 40 50</pre>
              <p className="mt-3 font-semibold text-charcoal">Expected Output</p>
              <pre className="mt-1 font-bold text-charcoal">20 10 40 30 50</pre>
            </div>

            {/* Public + Redacted Hidden Test Results */}
            <div className="space-y-2.5 border-t border-sand-line pt-4">
              <div className="flex items-center justify-between">
                <span className="inline-flex items-center gap-1.5 font-display text-xs font-bold text-charcoal">
                  <Terminal className="h-3.5 w-3.5 text-lavender-deep" aria-hidden="true" />
                  Execution Feedback (Simulated)
                </span>
                <span
                  className={`px-2.5 py-0.5 font-mono text-[10px] font-bold ${
                    evalMode === 'PASSED'
                      ? 'bg-olive-tint text-olive border border-olive-border'
                      : 'bg-terracotta-tint text-terracotta border border-terracotta-border'
                  }`}
                >
                  {evalMode === 'PASSED' ? 'COMPLETED · PASSED 100/100' : 'WRONG_ANSWER · 45/100'}
                </span>
              </div>

              <div className="space-y-1.5 font-mono text-[11px]">
                <div className="flex justify-between border border-olive-border bg-cream px-3 py-2 text-olive">
                  <span>Public Sample #1 (RR Rotation)</span>
                  <span>PASSED · 16 ms</span>
                </div>
                <div className="flex justify-between border border-olive-border bg-cream px-3 py-2 text-olive">
                  <span>Public Sample #2 (LR Double)</span>
                  <span>PASSED · 19 ms</span>
                </div>
                <div
                  className={`flex justify-between border px-3 py-2 ${
                    evalMode === 'PASSED'
                      ? 'border-lavender-border bg-lavender-tint text-lavender-deep'
                      : 'border-terracotta-border bg-terracotta-tint text-terracotta'
                  }`}
                >
                  <span>Hidden Grading Suite (Inputs Redacted)</span>
                  <span>{evalMode === 'PASSED' ? '3 / 3 PASSED' : '1 / 3 PASSED'}</span>
                </div>
              </div>
            </div>
          </section>

          {/* Right: Practical Restrained Charcoal Main.java Editor */}
          <section className="flex flex-col border border-charcoal bg-charcoal-editor lg:col-span-7">
            <div className="flex flex-wrap items-center justify-between gap-2 border-b border-sand-strong/30 bg-sand px-4 py-2.5">
              <div className="flex items-center gap-2 font-mono text-xs">
                <span className="bg-lavender px-2.5 py-0.5 font-semibold text-cream">
                  Main.java
                </span>
                <span className="text-charcoal-muted">Java 21 · UTF-8</span>
              </div>
              <div className="flex gap-2">
                <button
                  type="button"
                  onClick={() => setCode(AVL_STARTER_JAVA)}
                  className="inline-flex items-center gap-1 border border-sand-strong bg-cream px-3 py-1 text-xs font-semibold text-charcoal hover:bg-sand-soft"
                >
                  <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
                  Reset Starter
                </button>
                <button
                  type="button"
                  onClick={() =>
                    setEvalMode((prev) => (prev === 'PASSED' ? 'WRONG_ANSWER' : 'PASSED'))
                  }
                  className="inline-flex items-center gap-1.5 bg-charcoal px-3.5 py-1 text-xs font-semibold text-cream hover:bg-charcoal-ink"
                >
                  <Play className="h-3.5 w-3.5 text-mustard" aria-hidden="true" />
                  Toggle {evalMode === 'PASSED' ? 'Failure' : 'Pass'} State
                </button>
              </div>
            </div>

            <textarea
              aria-label="Main.java code editor"
              value={code}
              onChange={(e) => setCode(e.target.value)}
              rows={20}
              spellCheck={false}
              className="w-full flex-1 resize-none bg-charcoal-editor p-4 font-mono text-xs leading-relaxed text-[#F5EFE0] focus:outline-none"
            />
          </section>
        </div>
      )}
    </div>
  );
}