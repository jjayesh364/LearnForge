import { useState } from 'react';
import { BookOpen, CheckCircle2, Code2, HelpCircle, Lock, Play, RotateCcw } from 'lucide-react';
import { STUDIO_JAVA_CODE, WORKSPACE_CHAPTERS } from '../data/demoData';

export function CourseWorkspaceScreen() {
  const [selectedChapter, setSelectedChapter] = useState(3);
  const [studioMode, setStudioMode] = useState<'guide' | 'quiz' | 'coding'>('coding');
  const [quizChoice, setQuizChoice] = useState<number>(0);
  const [code, setCode] = useState(STUDIO_JAVA_CODE);
  const [runOutcome, setRunOutcome] = useState<'PASSED' | 'COMPILATION_ERROR'>('PASSED');

  return (
    <div className="space-y-5">
      {/* Guided Course Timeline Header */}
      <section className="rounded-2xl border border-stroke bg-surface p-5">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div>
            <span className="rounded-full bg-iris-50 px-3 py-0.5 font-mono text-xs font-semibold text-iris-700">
              CS-301 · Guided Chapter Studio
            </span>
            <h1 className="mt-2 font-display text-2xl font-bold tracking-tight text-graphite">
              Data Structures and Algorithms
            </h1>
            <p className="mt-1 text-xs text-slateText">
              Master chapter concepts and verify both assessments sequentially to unlock higher modules.
            </p>
          </div>
          <div className="rounded-xl border border-iris-100 bg-iris-50 px-4 py-2 text-xs font-medium text-iris-700">
            <strong>Unlock Rule:</strong> Pass <u>BOTH</u> Quiz &amp; Java Coding Test in Chapter 3
            to unlock Chapter 4.
          </div>
        </div>

        {/* Visual Milestone Stepper */}
        <div className="mt-5 grid gap-2 sm:grid-cols-5">
          {WORKSPACE_CHAPTERS.map((ch) => {
            const active = ch.num === selectedChapter;
            return (
              <button
                key={ch.num}
                type="button"
                disabled={ch.status === 'LOCKED'}
                onClick={() => setSelectedChapter(ch.num)}
                className={`rounded-xl border p-3 text-left transition-all ${
                  ch.status === 'LOCKED'
                    ? 'cursor-not-allowed border-stroke bg-wash/70 opacity-75'
                    : active
                      ? 'border-iris-600 bg-iris-50/70 ring-1 ring-iris-600'
                      : 'border-stroke bg-alabaster hover:border-iris-100'
                }`}
              >
                <div className="flex items-center justify-between text-[11px] font-bold">
                  <span className="font-display text-graphite">Chapter {ch.num}</span>
                  {ch.status === 'DONE' ? (
                    <CheckCircle2 className="h-4 w-4 text-mint-600" />
                  ) : ch.status === 'LOCKED' ? (
                    <Lock className="h-3.5 w-3.5 text-mutedText" />
                  ) : (
                    <span className="h-2.5 w-2.5 rounded-full bg-iris-600" />
                  )}
                </div>
                <p className="mt-1 text-xs font-semibold text-graphite">{ch.label}</p>
                <p className="mt-1 font-mono text-[10px] text-slateText">
                  Q: {ch.quiz} · C: {ch.code}
                </p>
              </button>
            );
          })}
        </div>
      </section>

      {/* Studio Mode Switcher */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="inline-flex gap-1 rounded-xl border border-stroke bg-surface p-1">
          <button
            type="button"
            onClick={() => setStudioMode('guide')}
            className={`inline-flex items-center gap-1.5 rounded-lg px-3.5 py-2 text-xs font-semibold ${
              studioMode === 'guide' ? 'bg-iris-600 text-white' : 'text-slateText hover:bg-wash'
            }`}
          >
            <BookOpen className="h-3.5 w-3.5" /> Learning Material
          </button>
          <button
            type="button"
            onClick={() => setStudioMode('quiz')}
            className={`inline-flex items-center gap-1.5 rounded-lg px-3.5 py-2 text-xs font-semibold ${
              studioMode === 'quiz' ? 'bg-iris-600 text-white' : 'text-slateText hover:bg-wash'
            }`}
          >
            <HelpCircle className="h-3.5 w-3.5" /> Focus Quiz Mode
          </button>
          <button
            type="button"
            onClick={() => setStudioMode('coding')}
            className={`inline-flex items-center gap-1.5 rounded-lg px-3.5 py-2 text-xs font-semibold ${
              studioMode === 'coding' ? 'bg-iris-600 text-white' : 'text-slateText hover:bg-wash'
            }`}
          >
            <Code2 className="h-3.5 w-3.5" /> Java Coding Studio
          </button>
        </div>

        <span className="font-mono text-[11px] text-mutedText">
          Interactive Design Concept · No Live Sandbox Connected
        </span>
      </div>

      {/* Mode Surfaces */}
      {studioMode === 'guide' ? (
        <article className="mx-auto max-w-3xl rounded-2xl border border-stroke bg-surface p-7">
          <span className="font-mono text-xs font-semibold text-iris-600">CHAPTER {selectedChapter} STUDY GUIDE</span>
          <h2 className="mt-1 font-display text-xl font-bold text-graphite">
            Maintaining Height Balance via AVL Rotations
          </h2>
          <p className="mt-3 text-sm leading-relaxed text-slateText">
            Self-balancing binary search trees guarantee worst-case logarithmic operations by restoring
            the balance invariant <code className="font-mono text-xs">|h(L) - h(R)| ≤ 1</code> after
            each mutation using local pointer re-linking.
          </p>
        </article>
      ) : studioMode === 'quiz' ? (
        <section className="mx-auto max-w-2xl rounded-2xl border border-stroke bg-surface p-6">
          <div className="flex items-center justify-between">
            <span className="font-mono text-xs font-semibold text-iris-600">FOCUS QUIZ · QUESTION 4 OF 5</span>
            <span className="rounded-full bg-mint-50 px-3 py-0.5 font-mono text-xs font-semibold text-mint-700">
              Gate Passed (88%)
            </span>
          </div>
          <h2 className="mt-3 font-display text-lg font-bold text-graphite">
            How many node rotations at most occur during a single AVL insertion?
          </h2>
          <div className="mt-4 space-y-2.5 text-xs">
            {[
              'At most one single or double rotation (O(1) structural repairs)',
              'O(log n) cascading rotations along the root path',
              'Up to O(n) pointer updates',
            ].map((choice, idx) => (
              <button
                key={choice}
                type="button"
                onClick={() => setQuizChoice(idx)}
                className={`block w-full rounded-xl border p-3.5 text-left font-medium ${
                  quizChoice === idx
                    ? idx === 0
                      ? 'border-mint-600 bg-mint-50 text-mint-700'
                      : 'border-red-400 bg-red-50 text-red-700'
                    : 'border-stroke bg-alabaster text-graphite hover:border-iris-600'
                }`}
              >
                {choice}
              </button>
            ))}
          </div>
          <p className="mt-4 rounded-xl bg-iris-50 p-3 text-xs text-iris-700">
            <strong>Explanation:</strong> Once the lowest unbalanced ancestor is rotated, subtree
            height returns to its pre-insertion value, ending rebalancing immediately.
          </p>
        </section>
      ) : (
        /* Interactive Java Coding Studio */
        <div className="grid gap-5 lg:grid-cols-12">
          <section className="space-y-4 rounded-2xl border border-stroke bg-surface p-5 lg:col-span-5">
            <div>
              <div className="flex items-center justify-between font-mono text-[11px] text-mutedText">
                <span>JAVA 21 LAB · CH. 3</span>
                <span>1000 MS · 256 MB</span>
              </div>
              <h2 className="mt-1 font-display text-lg font-bold text-graphite">
                Balanced AVL Preorder Serializer
              </h2>
              <p className="mt-2 text-xs leading-relaxed text-slateText">
                Insert <code className="font-mono">N</code> integers into an AVL tree and print its
                balanced preorder sequence separated by spaces.
              </p>
            </div>

            <div className="rounded-xl border border-stroke bg-alabaster p-3.5 font-mono text-[11px]">
              <p className="font-semibold text-graphite">Sample Input</p>
              <p className="mt-1 text-slateText">5{'\n'}10 20 30 40 50</p>
              <p className="mt-2.5 font-semibold text-graphite">Expected Stdout</p>
              <p className="mt-1 font-semibold text-mint-700">20 10 40 30 50</p>
            </div>

            <div className="space-y-2 border-t border-stroke pt-4">
              <div className="flex items-center justify-between">
                <span className="font-display text-xs font-bold text-graphite">
                  Submission Feedback (Simulated)
                </span>
                <span
                  className={`rounded-full border px-2.5 py-0.5 font-mono text-[10px] font-bold ${
                    runOutcome === 'PASSED'
                      ? 'border-mint-200 bg-mint-50 text-mint-700'
                      : 'border-red-200 bg-red-50 text-red-700'
                  }`}
                >
                  {runOutcome === 'PASSED' ? 'PASSED · 100/100' : 'COMPILATION_ERROR'}
                </span>
              </div>

              {runOutcome === 'PASSED' ? (
                <div className="space-y-1.5 font-mono text-[11px]">
                  <div className="flex justify-between rounded-lg bg-mint-50 px-3 py-2 text-mint-700">
                    <span>Public Sample #1 &amp; #2</span>
                    <span>PASSED · 16 ms</span>
                  </div>
                  <div className="flex justify-between rounded-lg bg-mint-50 px-3 py-2 text-mint-700">
                    <span>Hidden Tests (Inputs Redacted)</span>
                    <span>3 / 3 PASSED</span>
                  </div>
                </div>
              ) : (
                <pre className="rounded-lg border border-red-200 bg-red-50 p-3 font-mono text-[11px] text-red-800">
                  Main.java:24: error: missing return statement
                </pre>
              )}
            </div>
          </section>

          <section className="flex flex-col overflow-hidden rounded-2xl border border-stroke bg-surface lg:col-span-7">
            <div className="flex flex-wrap items-center justify-between gap-2 border-b border-stroke bg-alabaster px-4 py-2.5">
              <div className="flex items-center gap-2 font-mono text-xs">
                <span className="rounded-lg bg-iris-600 px-2.5 py-0.5 font-semibold text-white">
                  Main.java
                </span>
                <span className="text-mutedText">UTF-8 · Java 21</span>
              </div>
              <div className="flex gap-2">
                <button
                  type="button"
                  onClick={() => setCode(STUDIO_JAVA_CODE)}
                  className="inline-flex items-center gap-1 rounded-lg border border-strokeStrong bg-surface px-3 py-1 text-xs font-semibold text-slateText hover:bg-wash"
                >
                  <RotateCcw className="h-3.5 w-3.5" /> Reset
                </button>
                <button
                  type="button"
                  onClick={() =>
                    setRunOutcome((r) => (r === 'PASSED' ? 'COMPILATION_ERROR' : 'PASSED'))
                  }
                  className="inline-flex items-center gap-1.5 rounded-lg bg-iris-600 px-3.5 py-1 text-xs font-semibold text-white hover:bg-iris-700"
                >
                  <Play className="h-3.5 w-3.5" />
                  Simulate {runOutcome === 'PASSED' ? 'Compile Error' : 'Pass'}
                </button>
              </div>
            </div>

            <textarea
              aria-label="Main.java studio editor"
              value={code}
              onChange={(e) => setCode(e.target.value)}
              rows={20}
              spellCheck={false}
              className="w-full flex-1 resize-none bg-surface p-4 font-mono text-xs leading-relaxed text-graphite focus:outline-none"
            />
          </section>
        </div>
      )}
    </div>
  );
}