import { useState } from 'react';
import { BookOpen, CheckCircle2, Code2, HelpCircle, Lock, Play, RotateCcw } from 'lucide-react';
import { COURSE_CHAPTERS, STARTER_AVL_JAVA } from '../data/demoData';

export function CourseWorkspaceScreen() {
  const [selectedChapter, setSelectedChapter] = useState(3);
  const [mode, setMode] = useState<'material' | 'quiz' | 'coding'>('coding');
  const [code, setCode] = useState(STARTER_AVL_JAVA);
  const [evalOutcome, setEvalOutcome] = useState<'PASSED' | 'WRONG_ANSWER'>('PASSED');

  const currentChapter =
    COURSE_CHAPTERS.find((c) => c.number === selectedChapter) ?? COURSE_CHAPTERS[2];

  return (
    <div className="space-y-6">
      {/* Course Masthead + Chapter Numeral Stepper */}
      <div className="border-b border-rule pb-5">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div>
            <p className="font-mono text-[11px] uppercase tracking-[0.08em] text-crimson-700">
              CS-301 · Fall Semester 2026 · Dr. Kavita Iyer
            </p>
            <h1 className="mt-1 font-serif text-3xl font-bold tracking-tight text-oxford-900">
              Data Structures and Algorithms
            </h1>
            <p className="mt-1 max-w-3xl text-sm text-graphite">
              Rigorous study of balanced tree invariants, amortized complexity, and graph algorithms
              backed by verified Java 21 execution.
            </p>
          </div>
          <div className="border border-rule bg-paper px-4 py-2.5 text-right">
            <p className="font-mono text-[10px] uppercase tracking-wider text-ash">Course Progress</p>
            <p className="font-serif text-lg font-bold text-oxford-900 tabular-nums">
              2 / 5 Chapters Cleared
            </p>
          </div>
        </div>

        {/* Horizontal Chapter Folio Strip */}
        <nav aria-label="Chapter timeline" className="mt-5 grid gap-2 sm:grid-cols-5">
          {COURSE_CHAPTERS.map((ch) => {
            const isSelected = ch.number === selectedChapter;
            return (
              <button
                key={ch.number}
                type="button"
                disabled={ch.state === 'LOCKED'}
                onClick={() => setSelectedChapter(ch.number)}
                className={`border p-3 text-left transition-colors ${
                  ch.state === 'LOCKED'
                    ? 'cursor-not-allowed border-rule bg-parchment/50 opacity-75'
                    : isSelected
                      ? 'border-oxford-900 bg-paper ring-1 ring-oxford-900'
                      : 'border-rule bg-paper hover:bg-parchment/40'
                }`}
              >
                <div className="flex items-center justify-between font-mono text-[10px]">
                  <span className="font-semibold text-oxford-900">CH. {ch.numeral}</span>
                  {ch.state === 'COMPLETED' ? (
                    <CheckCircle2 className="h-3.5 w-3.5 text-sage-700" aria-hidden="true" />
                  ) : ch.state === 'LOCKED' ? (
                    <Lock className="h-3.5 w-3.5 text-ash" aria-hidden="true" />
                  ) : (
                    <span className="text-crimson-700 font-semibold">ACTIVE</span>
                  )}
                </div>
                <p className="mt-1 line-clamp-1 text-xs font-semibold text-charcoal">{ch.title}</p>
              </button>
            );
          })}
        </nav>

        {/* Explicit Dual-Gate Policy Banner */}
        <div className="mt-4 flex flex-wrap items-center justify-between gap-3 border border-oxford-900/20 bg-oxford-50 px-4 py-2.5 text-xs">
          <p className="font-medium text-oxford-900">
            <strong>Progression Gate Policy:</strong> Pass <u>BOTH</u> the Chapter Quiz (≥ 75%) and
            the Java Coding Test (≥ 70%) to unlock Chapter {currentChapter.number + 1}.
          </p>
          <div className="flex flex-wrap gap-3 font-mono text-[11px]">
            <span className={currentChapter.quizPassed ? 'text-sage-700 font-semibold' : 'text-ochre-700'}>
              Quiz: {currentChapter.quizScore ?? 'Not Attempted'}
            </span>
            <span className="text-ash">·</span>
            <span className={currentChapter.codingPassed ? 'text-sage-700 font-semibold' : 'text-crimson-700 font-semibold'}>
              Java Lab: {currentChapter.codingScore ?? 'Locked'}
            </span>
          </div>
        </div>
      </div>

      {/* Mode Switcher Tabs */}
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-rule">
        <div className="flex gap-1" role="tablist" aria-label="Chapter workspace views">
          <button
            type="button"
            role="tab"
            aria-selected={mode === 'material'}
            onClick={() => setMode('material')}
            className={`inline-flex items-center gap-2 border-b-2 px-4 py-2.5 text-xs font-semibold ${
              mode === 'material'
                ? 'border-oxford-900 bg-paper text-oxford-900'
                : 'border-transparent text-graphite hover:text-oxford-900'
            }`}
          >
            <BookOpen className="h-3.5 w-3.5" aria-hidden="true" />
            Study Monograph
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={mode === 'quiz'}
            onClick={() => setMode('quiz')}
            className={`inline-flex items-center gap-2 border-b-2 px-4 py-2.5 text-xs font-semibold ${
              mode === 'quiz'
                ? 'border-oxford-900 bg-paper text-oxford-900'
                : 'border-transparent text-graphite hover:text-oxford-900'
            }`}
          >
            <HelpCircle className="h-3.5 w-3.5" aria-hidden="true" />
            Chapter Quiz (Passed 88%)
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={mode === 'coding'}
            onClick={() => setMode('coding')}
            className={`inline-flex items-center gap-2 border-b-2 px-4 py-2.5 text-xs font-semibold ${
              mode === 'coding'
                ? 'border-oxford-900 bg-paper text-oxford-900'
                : 'border-transparent text-graphite hover:text-oxford-900'
            }`}
          >
            <Code2 className="h-3.5 w-3.5" aria-hidden="true" />
            Java Coding Laboratory
          </button>
        </div>
        <span className="font-mono text-[11px] text-ash">
          Design Mockup · Execution Simulated Locally
        </span>
      </div>

      {/* Mode Content */}
      {mode === 'material' ? (
        <article className="mx-auto max-w-[72ch] border border-rule bg-paper p-8">
          <p className="font-mono text-xs text-crimson-700">CHAPTER {currentChapter.numeral} MONOGRAPH</p>
          <h2 className="mt-1 font-serif text-2xl font-bold text-oxford-900">
            {currentChapter.title}
          </h2>
          <p className="mt-4 text-sm leading-7 text-charcoal">
            An AVL tree maintains strict height balance such that for every node <em className="font-serif">v</em>,
            the height difference between its left and right subtrees satisfies{' '}
            <code className="font-mono text-xs">|height(L) - height(R)| ≤ 1</code>. Consequently, lookup,
            insertion, and deletion execute in worst-case <code className="font-mono text-xs">O(log n)</code> time.
          </p>
          <div className="mt-6 border-l-2 border-oxford-900 bg-ivory p-4 text-xs leading-relaxed text-graphite">
            <strong>Key Invariant:</strong> Left-Right (LR) imbalances occur when inserting into the right
            subtree of a left-heavy child; repair requires a left rotation at the child followed by a
            right rotation at the ancestor.
          </div>
        </article>
      ) : mode === 'quiz' ? (
        <section className="mx-auto max-w-3xl border border-rule bg-paper p-6">
          <div className="flex items-center justify-between border-b border-rule pb-3">
            <h2 className="font-serif text-xl font-bold text-oxford-900">
              Chapter {currentChapter.numeral} Conceptual Quiz
            </h2>
            <span className="border border-sage-200 bg-sage-50 px-2.5 py-1 font-mono text-xs font-semibold text-sage-700">
              Attempt #1 · Passed 88% (Threshold 75%)
            </span>
          </div>
          <p className="mt-4 text-sm font-medium text-charcoal">
            Question 4 of 5: What is the maximum number of rotations performed to rebalance an AVL
            tree immediately after a single key insertion?
          </p>
          <div className="mt-4 space-y-2 text-xs">
            {[
              'At most 1 single or double rotation (O(1) structural repairs)',
              'O(log n) rotations cascading cleanly to the root',
              'Up to n/2 rotations along the rightmost spine',
            ].map((opt, i) => (
              <div
                key={opt}
                className={`border p-3 ${
                  i === 0
                    ? 'border-sage-700 bg-sage-50 font-semibold text-sage-700'
                    : 'border-rule bg-ivory text-graphite'
                }`}
              >
                {i === 0 ? '✓ ' : ''}
                {opt}
              </div>
            ))}
          </div>
        </section>
      ) : (
        /* Immersive Coding Lab Split Folio */
        <div className="grid gap-6 lg:grid-cols-12">
          {/* Left: Problem Prompt & Sample I/O */}
          <section className="space-y-5 border border-rule bg-paper p-6 lg:col-span-5">
            <div>
              <div className="flex items-center justify-between font-mono text-[11px] text-ash">
                <span>PROBLEM · AVL-INSERT</span>
                <span>1000 ms · 256 MB</span>
              </div>
              <h2 className="mt-1 font-serif text-xl font-bold text-oxford-900">
                Balanced AVL Preorder Serializer
              </h2>
              <p className="mt-2.5 text-xs leading-relaxed text-charcoal">
                Insert a sequence of <code className="font-mono">N</code> distinct integers into an
                initially empty AVL tree and print the resulting preorder traversal separated by
                single spaces.
              </p>
            </div>

            <div className="space-y-3 border-t border-rule pt-4">
              <p className="font-mono text-[11px] font-semibold uppercase tracking-wider text-oxford-900">
                Public Sample Verification
              </p>
              <div className="border border-rule bg-ivory p-3 font-mono text-[11px]">
                <p className="text-ash">Sample Input</p>
                <p className="mt-0.5 text-charcoal">5</p>
                <p className="text-charcoal">10 20 30 40 50</p>
                <p className="mt-2 text-ash">Expected Output</p>
                <p className="mt-0.5 font-semibold text-oxford-900">20 10 40 30 50</p>
              </div>
            </div>

            {/* Test-case feedback & Execution Status */}
            <div className="space-y-2.5 border-t border-rule pt-4">
              <div className="flex items-center justify-between">
                <span className="font-mono text-[11px] font-semibold uppercase text-oxford-900">
                  Evaluation Status (Simulated)
                </span>
                <span
                  className={`border px-2 py-0.5 font-mono text-[10px] font-semibold ${
                    evalOutcome === 'PASSED'
                      ? 'border-sage-200 bg-sage-50 text-sage-700'
                      : 'border-crimson-200 bg-crimson-50 text-crimson-800'
                  }`}
                >
                  {evalOutcome === 'PASSED' ? 'COMPLETED · 100/100' : 'WRONG_ANSWER · 40/100'}
                </span>
              </div>
              <ul className="space-y-1.5 font-mono text-[11px]">
                <li className="flex justify-between border border-sage-200 bg-sage-50 px-3 py-1.5 text-sage-700">
                  <span>Public Case #1 (Ascending RR)</span>
                  <span>PASSED · 18 ms</span>
                </li>
                <li className="flex justify-between border border-sage-200 bg-sage-50 px-3 py-1.5 text-sage-700">
                  <span>Public Case #2 (Zigzag LR/RL)</span>
                  <span>PASSED · 21 ms</span>
                </li>
                <li
                  className={`flex justify-between border px-3 py-1.5 ${
                    evalOutcome === 'PASSED'
                      ? 'border-sage-200 bg-sage-50 text-sage-700'
                      : 'border-crimson-200 bg-crimson-50 text-crimson-800'
                  }`}
                >
                  <span>Hidden Grading Cases (Inputs Redacted)</span>
                  <span>{evalOutcome === 'PASSED' ? '3 / 3 PASSED' : '1 / 3 PASSED'}</span>
                </li>
              </ul>
            </div>
          </section>

          {/* Right: Java 21 Code Editor */}
          <section className="flex flex-col border border-rule bg-paper lg:col-span-7">
            <div className="flex flex-wrap items-center justify-between gap-2 border-b border-rule bg-parchment/70 px-4 py-2.5">
              <div className="flex items-center gap-2 font-mono text-xs">
                <span className="rounded-sm bg-oxford-900 px-2 py-0.5 text-[11px] font-semibold text-ivory">
                  Main.java
                </span>
                <span className="text-ash">Java 21 LTS · UTF-8</span>
              </div>
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={() => setCode(STARTER_AVL_JAVA)}
                  className="inline-flex items-center gap-1 rounded-sm border border-ruleDark bg-paper px-2.5 py-1 text-xs font-medium text-graphite hover:bg-ivory"
                >
                  <RotateCcw className="h-3 w-3" aria-hidden="true" />
                  Reset Starter
                </button>
                <button
                  type="button"
                  onClick={() => setEvalOutcome((o) => (o === 'PASSED' ? 'WRONG_ANSWER' : 'PASSED'))}
                  className="inline-flex items-center gap-1.5 rounded-sm bg-oxford-900 px-3 py-1 text-xs font-semibold text-ivory hover:bg-oxford-800"
                >
                  <Play className="h-3 w-3" aria-hidden="true" />
                  Preview Evaluation ({evalOutcome === 'PASSED' ? 'Toggle Fail' : 'Toggle Pass'})
                </button>
              </div>
            </div>

            <textarea
              aria-label="Main.java editor"
              value={code}
              onChange={(e) => setCode(e.target.value)}
              spellCheck={false}
              rows={20}
              className="w-full flex-1 resize-none bg-ivory/40 p-4 font-mono text-xs leading-relaxed text-charcoal focus:outline-none"
            />
          </section>
        </div>
      )}
    </div>
  );
}