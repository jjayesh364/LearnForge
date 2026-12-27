const FENCED_CODE_BLOCK = /```[\s\S]*?```/g;
const INLINE_CODE_SPAN = /`[^`]+`/g;
const INLINE_DOLLAR_MATH = /(?<!\\)\$([^$\r\n]{1,120})(?<!\\)\$/g;
const DECIMAL_PLACEHOLDER = /<([a-z][a-z0-9_]*)_with_(2|two)_decimal_places>/g;
const SNAKE_CASE_PLACEHOLDER = /<([a-z][a-z0-9_]{1,60})>/g;
const BR_TAG = /<br\s*\/?>/gi;
const RAW_HTML_INLINE_TAG = /<\/?(?:p|div|span|script|style|iframe|object|embed|b|i|em|strong)\b[^>]*>/gi;

const LATEX_TEXT_CMD = /\\(?:text|mathrm|mathbf|mathit|operatorname)\{([^{}]*)\}/g;
const LATEX_FRAC_CMD = /\\frac\{([^{}]+)\}\{([^{}]+)\}/g;
const LATEX_SQRT_CMD = /\\sqrt\{([^{}]+)\}/g;

function looksLikeLatexOrVariable(inner: string): boolean {
  const trimmed = inner.trim();
  if (!trimmed) return false;
  if (/^\d+(?:\.\d+)?(?:\s*(?:and|to|or|[-+]).*)?$/.test(trimmed)) {
    return trimmed.includes('\\') || trimmed.includes('<=') || trimmed.includes('>=');
  }
  return (
    /^[A-Za-z][A-Za-z0-9_]*$/.test(trimmed) ||
    trimmed.includes('\\') ||
    trimmed.includes('^') ||
    trimmed.includes('_') ||
    trimmed.includes('<=') ||
    trimmed.includes('>=') ||
    trimmed.includes('=')
  );
}

function normalizeMathBody(expr: string): string {
  let s = expr.trim();
  s = s.replace(LATEX_FRAC_CMD, '$1/$2');
  s = s.replace(LATEX_SQRT_CMD, 'sqrt($1)');
  let prev: string;
  do {
    prev = s;
    s = s.replace(LATEX_TEXT_CMD, '$1');
  } while (s !== prev);

  return s
    .replace(/\\times/g, '×')
    .replace(/\\cdot/g, '·')
    .replace(/\\div/g, '÷')
    .replace(/\\pm/g, '±')
    .replace(/\\pi/g, 'π')
    .replace(/\\leq/g, '≤')
    .replace(/\\le/g, '≤')
    .replace(/\\geq/g, '≥')
    .replace(/\\ge/g, '≥')
    .replace(/\\neq/g, '≠')
    .replace(/\\ne/g, '≠')
    .replace(/\\log/g, 'log')
    .replace(/\\Theta/g, 'Θ')
    .replace(/\\Omega/g, 'Ω')
    .replace(/\\_/g, '_')
    .replace(/\^{2}/g, '²')
    .replace(/\^2/g, '²')
    .replace(/\^{3}/g, '³')
    .replace(/\^3/g, '³')
    .replace(/\s{2,}/g, ' ')
    .trim();
}

function replaceTemplatePlaceholders(text: string): string {
  return text
    .replace(DECIMAL_PLACEHOLDER, '$1 (formatted to two decimal places)')
    .replace(SNAKE_CASE_PLACEHOLDER, '$1');
}

function formatNonFencedSegment(text: string): string {
  const inlineCodes: string[] = [];
  const withInlineTokens = text.replace(INLINE_CODE_SPAN, (match) => {
    const idx = inlineCodes.length;
    inlineCodes.push(replaceTemplatePlaceholders(match));
    return `\u0000INLINECODE${idx}\u0000`;
  });

  let prose = withInlineTokens
    .replace(BR_TAG, '\n')
    .replace(RAW_HTML_INLINE_TAG, '')
    .replace(INLINE_DOLLAR_MATH, (full, inner: string) =>
      looksLikeLatexOrVariable(inner) ? normalizeMathBody(inner) : full,
    );

  prose = replaceTemplatePlaceholders(prose);

  inlineCodes.forEach((span, idx) => {
    prose = prose.replace(`\u0000INLINECODE${idx}\u0000`, span);
  });
  return prose;
}

/**
 * Formats generated coding assessment prose/spec fields cleanly for UI display
 * without mutating fenced Java code blocks or Java generics (`List<String>`).
 */
export function formatCodingProse(raw: string | null | undefined): string {
  if (!raw || !raw.trim()) {
    return raw ?? '';
  }

  const preservedBlocks: string[] = [];
  const withFencedTokens = raw.replace(FENCED_CODE_BLOCK, (block) => {
    const idx = preservedBlocks.length;
    preservedBlocks.push(block);
    return `\u0000CODEBLOCK${idx}\u0000`;
  });

  let formatted = formatNonFencedSegment(withFencedTokens);
  preservedBlocks.forEach((block, idx) => {
    formatted = formatted.replace(`\u0000CODEBLOCK${idx}\u0000`, block);
  });
  return formatted;
}
