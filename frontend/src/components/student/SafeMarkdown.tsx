import { Fragment } from 'react';
import { formatCodingProse } from '../../utils/codingTextFormatter';

function renderInline(text: string): React.ReactNode[] {
  // Pure React node formatting for `code` and **bold** without HTML parsing or dangerouslySetInnerHTML
  const tokens = text.split(/(`[^`]+`|\*\*[^*]+\*\*)/g);
  return tokens.map((token, idx) => {
    if (token.startsWith('`') && token.endsWith('`') && token.length >= 2) {
      return (
        <code
          key={idx}
          className="rounded-control border border-sand-line bg-sand-soft px-1 py-0.5 font-mono text-[0.85em] text-charcoal"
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
    return <Fragment key={idx}>{token}</Fragment>;
  });
}

export function SafeMarkdown({ content, className }: { content: string | null | undefined; className?: string }) {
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
      i++; // Skip closing fence
      blocks.push(
        <pre
          key={`code-${i}`}
          className="overflow-x-auto rounded-control border border-charcoal bg-charcoal-editor p-3 font-mono text-xs leading-relaxed text-cream"
        >
          <code>{codeLines.join('\n')}</code>
        </pre>,
      );
      continue;
    }

    if (!trimmed) {
      i++;
      continue;
    }

    if (trimmed.startsWith('### ')) {
      blocks.push(
        <h4 key={`h3-${i}`} className="font-display text-sm font-bold text-charcoal">
          {renderInline(trimmed.slice(4))}
        </h4>,
      );
      i++;
      continue;
    }

    if (trimmed.startsWith('## ')) {
      blocks.push(
        <h4 key={`h2-${i}`} className="font-display text-base font-bold text-charcoal">
          {renderInline(trimmed.slice(3))}
        </h4>,
      );
      i++;
      continue;
    }

    if (trimmed.startsWith('# ')) {
      blocks.push(
        <h3 key={`h1-${i}`} className="font-display text-lg font-bold text-charcoal">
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
        <ul key={`ul-${i}`} className="list-disc space-y-1 pl-5 text-sm leading-relaxed text-charcoal">
          {items.map((item, idx) => (
            <li key={idx}>{renderInline(item)}</li>
          ))}
        </ul>,
      );
      continue;
    }

    const paraLines: string[] = [];
    while (
      i < lines.length &&
      lines[i].trim() !== '' &&
      !lines[i].trim().startsWith('```') &&
      !lines[i].trim().startsWith('#') &&
      !lines[i].trim().startsWith('- ') &&
      !lines[i].trim().startsWith('* ')
    ) {
      paraLines.push(lines[i]);
      i++;
    }
    blocks.push(
      <p key={`p-${i}`} className="text-sm leading-relaxed text-charcoal">
        {renderInline(paraLines.join(' '))}
      </p>,
    );
  }

  return <div className={className ? `space-y-2.5 ${className}` : 'space-y-2.5'}>{blocks}</div>;
}
