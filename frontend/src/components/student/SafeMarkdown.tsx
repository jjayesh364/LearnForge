import { Fragment, useState } from 'react';
import { Check, Copy } from 'lucide-react';
import { formatCodingProse } from '../../utils/codingTextFormatter';

const LATEX_SYMBOLS: Array<[RegExp, string]> = [
  [/\\infty/g, '∞'],
  [/\\times/g, '×'],
  [/\\cdot/g, '·'],
  [/\\leq?/g, '≤'],
  [/\\geq?/g, '≥'],
  [/\\neq/g, '≠'],
  [/\\approx/g, '≈'],
  [/\\pm/g, '±'],
  [/\\to/g, '→'],
  [/\\rightarrow/g, '→'],
  [/\\leftarrow/g, '←'],
  [/\\leftrightarrow/g, '↔'],
  [/\\Rightarrow/g, '⇒'],
  [/\\in/g, '∈'],
  [/\\notin/g, '∉'],
  [/\\subset/g, '⊂'],
  [/\\subseteq/g, '⊆'],
  [/\\cup/g, '∪'],
  [/\\cap/g, '∩'],
  [/\\sum/g, '∑'],
  [/\\prod/g, '∏'],
  [/\\sqrt\{([^}]+)\}/g, '√($1)'],
  [/\\frac\{([^}]+)\}\{([^}]+)\}/g, '($1)/($2)'],
  [/\\Theta/g, 'Θ'],
  [/\\Omega/g, 'Ω'],
  [/\\alpha/g, 'α'],
  [/\\beta/g, 'β'],
  [/\\gamma/g, 'γ'],
  [/\\delta/g, 'δ'],
  [/\\theta/g, 'θ'],
  [/\\lambda/g, 'λ'],
  [/\\sigma/g, 'σ'],
  [/\\log/g, 'log'],
  [/\\min/g, 'min'],
  [/\\max/g, 'max'],
  [/\\text\{([^}]+)\}/g, '$1'],
  [/\\mathrm\{([^}]+)\}/g, '$1'],
];

function renderMathExpression(expr: string, keyPrefix: string): React.ReactNode {
  let clean = expr.trim();
  for (const [pattern, replacement] of LATEX_SYMBOLS) {
    clean = clean.replace(pattern, replacement);
  }
  clean = clean.replace(/\\([a-zA-Z]+)/g, '$1');

  // Render superscripts ^{...} / ^x and subscripts _{...} / _x cleanly
  const parts = clean.split(/(\^\{[^}]+\}|\^[A-Za-z0-9]|_\{[^}]+\}|_[A-Za-z0-9])/g);
  return (
    <span
      key={keyPrefix}
      className="inline-block rounded bg-lavender-tint/45 px-1 py-0.5 font-serif text-[0.95em] italic text-charcoal-ink"
    >
      {parts.map((part, idx) => {
        if (part.startsWith('^')) {
          const val = part.startsWith('^{') ? part.slice(2, -1) : part.slice(1);
          return <sup key={idx}>{val}</sup>;
        }
        if (part.startsWith('_')) {
          const val = part.startsWith('_{') ? part.slice(2, -1) : part.slice(1);
          return <sub key={idx}>{val}</sub>;
        }
        return <Fragment key={idx}>{part}</Fragment>;
      })}
    </span>
  );
}

function renderInline(text: string): React.ReactNode[] {
  // Pure React node formatting for `code`, **bold**, and $math$ without dangerouslySetInnerHTML
  const tokens = text.split(/(`[^`]+`|\*\*[^*]+\*\*|\$[^$\n]+\$)/g);
  return tokens.map((token, idx) => {
    if (token.startsWith('`') && token.endsWith('`') && token.length >= 2) {
      return (
        <code
          key={idx}
          className="rounded-md border border-sand-line bg-sand-soft px-1.5 py-0.5 font-mono text-[0.85em] text-charcoal"
        >
          {token.slice(1, -1)}
        </code>
      );
    }
    if (token.startsWith('**') && token.endsWith('**') && token.length >= 4) {
      return (
        <strong key={idx} className="font-semibold text-charcoal">
          {token.slice(2, -2)}
        </strong>
      );
    }
    if (token.startsWith('$') && token.endsWith('$') && token.length >= 3) {
      return renderMathExpression(token.slice(1, -1), `math-${idx}`);
    }
    return <Fragment key={idx}>{token}</Fragment>;
  });
}

function CodeBlock({ code }: { code: string }) {
  const [copied, setCopied] = useState(false);

  const handleCopy = async () => {
    try {
      await navigator.clipboard?.writeText(code);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1800);
    } catch {
      // Ignore clipboard unavailability in restricted environments
    }
  };

  return (
    <div className="group relative overflow-hidden rounded-xl border border-charcoal bg-charcoal-editor">
      <div className="flex items-center justify-between border-b border-white/10 px-3 py-1.5 text-[11px] text-[#a4a9b1]">
        <span className="font-mono">Code</span>
        <button
          type="button"
          onClick={() => void handleCopy()}
          className="inline-flex items-center gap-1 rounded px-2 py-0.5 font-sans text-[11px] font-medium text-[#f5f5f4] hover:bg-white/10"
        >
          {copied ? (
            <>
              <Check className="h-3 w-3 text-[#7ae0b4]" aria-hidden="true" />
              <span>Copied</span>
            </>
          ) : (
            <>
              <Copy className="h-3 w-3" aria-hidden="true" />
              <span>Copy</span>
            </>
          )}
        </button>
      </div>
      <pre className="overflow-x-auto p-3.5 font-mono text-xs leading-relaxed text-[#f5f5f4]">
        <code className="text-[#f5f5f4]">{code}</code>
      </pre>
    </div>
  );
}

export function SafeMarkdown({
  content,
  className,
}: {
  content: string | null | undefined;
  className?: string;
}) {
  if (!content || !content.trim()) {
    return null;
  }

  const normalized = formatCodingProse(content);
  const lines = normalized.replace(/\r\n/g, '\n').split('\n');
  const blocks: React.ReactNode[] = [];
  let i = 0;

  while (i < lines.length) {
    const line = lines[i];
    const trimmed = line.trim();

    if (trimmed.startsWith('```')) {
      const codeLines: string[] = [];
      i++;
      while (i < lines.length && !lines[i].trim().startsWith('```')) {
        codeLines.push(lines[i]);
        i++;
      }
      i++;
      blocks.push(<CodeBlock key={`code-${i}`} code={codeLines.join('\n')} />);
      continue;
    }

    if (trimmed.startsWith('$$')) {
      const mathLines: string[] = [];
      if (trimmed.length > 2 && trimmed.endsWith('$$')) {
        mathLines.push(trimmed.slice(2, -2));
        i++;
      } else {
        i++;
        while (i < lines.length && !lines[i].trim().endsWith('$$')) {
          mathLines.push(lines[i]);
          i++;
        }
        i++;
      }
      blocks.push(
        <div
          key={`dmath-${i}`}
          className="my-2 overflow-x-auto rounded-xl border border-lavender-border bg-lavender-tint/30 px-4 py-3 text-center"
        >
          {renderMathExpression(mathLines.join(' '), `dm-${i}`)}
        </div>,
      );
      continue;
    }

    if (!trimmed) {
      i++;
      continue;
    }

    if (trimmed.startsWith('### ')) {
      blocks.push(
        <h4 key={`h3-${i}`} className="pt-1 font-display text-sm font-bold text-charcoal">
          {renderInline(trimmed.slice(4))}
        </h4>,
      );
      i++;
      continue;
    }

    if (trimmed.startsWith('## ')) {
      blocks.push(
        <h4 key={`h2-${i}`} className="pt-2 font-display text-base font-bold text-charcoal">
          {renderInline(trimmed.slice(3))}
        </h4>,
      );
      i++;
      continue;
    }

    if (trimmed.startsWith('# ')) {
      blocks.push(
        <h3 key={`h1-${i}`} className="pt-2 font-display text-lg font-bold text-charcoal">
          {renderInline(trimmed.slice(2))}
        </h3>,
      );
      i++;
      continue;
    }

    if (trimmed.startsWith('- ') || trimmed.startsWith('* ')) {
      const items: string[] = [];
      while (i < lines.length && (lines[i].trim().startsWith('- ') || lines[i].trim().startsWith('* '))) {
        items.push(lines[i].trim().slice(2));
        i++;
      }
      blocks.push(
        <ul key={`ul-${i}`} className="list-disc space-y-1.5 pl-5 text-sm leading-relaxed text-charcoal">
          {items.map((item, idx) => (
            <li key={idx}>{renderInline(item)}</li>
          ))}
        </ul>,
      );
      continue;
    }

    if (/^\d+\.\s+/.test(trimmed)) {
      const items: string[] = [];
      while (i < lines.length && /^\d+\.\s+/.test(lines[i].trim())) {
        items.push(lines[i].trim().replace(/^\d+\.\s+/, ''));
        i++;
      }
      blocks.push(
        <ol key={`ol-${i}`} className="list-decimal space-y-1.5 pl-5 text-sm leading-relaxed text-charcoal">
          {items.map((item, idx) => (
            <li key={idx}>{renderInline(item)}</li>
          ))}
        </ol>,
      );
      continue;
    }

    const paraLines: string[] = [];
    while (
      i < lines.length &&
      lines[i].trim() !== '' &&
      !lines[i].trim().startsWith('```') &&
      !lines[i].trim().startsWith('$$') &&
      !lines[i].trim().startsWith('#') &&
      !lines[i].trim().startsWith('- ') &&
      !lines[i].trim().startsWith('* ') &&
      !/^\d+\.\s+/.test(lines[i].trim())
    ) {
      paraLines.push(lines[i].trim());
      i++;
    }
    blocks.push(
      <p key={`p-${i}`} className="text-sm leading-relaxed text-charcoal">
        {renderInline(paraLines.join(' '))}
      </p>,
    );
  }

  return <div className={className ? `space-y-3 ${className}` : 'space-y-3'}>{blocks}</div>;
}
