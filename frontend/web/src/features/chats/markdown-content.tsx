import {
  concentric,
  isSafeHttpUrl,
  parseInlineTokens,
  parseMarkdownBlocks,
  Radii,
  type InlineToken,
} from '@yuki/core';
import { Fragment, useState } from 'react';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

const CODE_BLOCK_RADIUS = concentric(Radii.bubble, 10);

function InlineRenderer({
  tokens,
  isMine,
}: {
  tokens: InlineToken[];
  isMine: boolean;
}) {
  return (
    <>
      {tokens.map((tok, idx) => {
        switch (tok.type) {
          case 'text':
            return <Fragment key={idx}>{tok.text}</Fragment>;
          case 'code':
            return (
              <code
                key={idx}
                className="rounded-[5px] px-1.5 py-0.5 font-mono text-[12px]"
                style={{
                  backgroundColor: isMine ? 'rgba(255,255,255,0.2)' : 'var(--fill-subtle)',
                }}
              >
                {tok.text}
              </code>
            );
          case 'bold':
            return (
              <strong key={idx} className="font-bold">
                <InlineRenderer tokens={tok.children} isMine={isMine} />
              </strong>
            );
          case 'italic':
            return (
              <em key={idx} className="italic">
                <InlineRenderer tokens={tok.children} isMine={isMine} />
              </em>
            );
          case 'bold-italic':
            return (
              <strong key={idx} className="font-bold italic">
                <InlineRenderer tokens={tok.children} isMine={isMine} />
              </strong>
            );
          case 'strike':
            return (
              <del key={idx} className="line-through opacity-75">
                <InlineRenderer tokens={tok.children} isMine={isMine} />
              </del>
            );
          case 'link':
            if (!isSafeHttpUrl(tok.url)) {
              return <Fragment key={idx}>{tok.label}</Fragment>;
            }
            return (
              <a
                key={idx}
                href={tok.url}
                target="_blank"
                rel="noopener noreferrer"
                className="underline underline-offset-2"
                style={{ color: isMine ? '#FFFFFF' : 'var(--accent)' }}
              >
                {tok.label}
              </a>
            );
        }
      })}
    </>
  );
}

function CodeBlock({ lang, code, isMine }: { lang: string; code: string; isMine: boolean }) {
  const { t } = useAppTranslation();
  const [copied, setCopied] = useState(false);

  const handleCopy = () => {
    void navigator.clipboard?.writeText(code).then(() => {
      setCopied(true);
      setTimeout(() => setCopied(false), 1600);
    });
  };

  return (
    <div
      className="my-1.5 overflow-hidden"
      style={{
        borderRadius: CODE_BLOCK_RADIUS,
        backgroundColor: isMine ? 'rgba(0,0,0,0.22)' : 'var(--fill-secondary)',
      }}
    >
      <div
        className="flex items-center justify-between px-3 py-1.5 text-[11.5px]"
        style={{
          color: isMine ? 'rgba(255,255,255,0.78)' : 'var(--text-secondary)',
        }}
      >
        <span className="font-mono font-semibold uppercase">{lang || 'code'}</span>
        <button
          type="button"
          onClick={handleCopy}
          className="flex items-center gap-1 border-0 bg-transparent text-[11.5px] font-semibold text-current transition-opacity hover:opacity-80"
        >
          <AppIcon name={copied ? 'check' : 'copy'} size={13} color="currentColor" />
          <span>{copied ? t('chat.copied') : t('chat.copy')}</span>
        </button>
      </div>
      <pre className="m-0 overflow-x-auto px-3 pb-2.5 font-mono text-[12px] leading-[17.5px]">
        <code>{code}</code>
      </pre>
    </div>
  );
}

export function MarkdownContent({ text, isMine }: { text: string; isMine: boolean }) {
  const blocks = parseMarkdownBlocks(text);

  return (
    <div className="flex flex-col gap-1.5 text-[13.5px] leading-[19.5px] break-words">
      {blocks.map((block, idx) => {
        switch (block.type) {
          case 'code':
            return <CodeBlock key={idx} lang={block.lang} code={block.code} isMine={isMine} />;
          case 'heading': {
            const HeadingTag = block.level === 1 ? 'h2' : block.level === 2 ? 'h3' : 'h4';
            const sizeClass =
              block.level === 1
                ? 'm-0 text-[15.5px] font-bold'
                : block.level === 2
                  ? 'm-0 text-[14.5px] font-bold'
                  : 'm-0 text-[13.5px] font-semibold';
            return (
              <HeadingTag key={idx} className={sizeClass}>
                <InlineRenderer tokens={parseInlineTokens(block.text)} isMine={isMine} />
              </HeadingTag>
            );
          }
          case 'rule':
            return (
              <hr
                key={idx}
                className="my-1 border-0"
                style={{
                  height: 1,
                  backgroundColor: isMine ? 'rgba(255,255,255,0.24)' : 'var(--fill-subtle)',
                }}
              />
            );
          case 'quote':
            return (
              <blockquote
                key={idx}
                className="m-0 pl-3 whitespace-pre-wrap"
                style={{
                  borderLeft: `3px solid ${isMine ? 'rgba(255,255,255,0.5)' : 'var(--accent)'}`,
                  color: isMine ? 'rgba(255,255,255,0.88)' : 'var(--text-secondary)',
                }}
              >
                <InlineRenderer tokens={parseInlineTokens(block.text)} isMine={isMine} />
              </blockquote>
            );
          case 'list': {
            const isOrdered = /^\d+[.)]/.test(block.items[0]?.marker ?? '');
            const ListTag = isOrdered ? 'ol' : 'ul';
            return (
              <ListTag key={idx} role="list" className="m-0 flex list-none flex-col gap-1 p-0">
                {block.items.map((item, j) => (
                  <li
                    key={j}
                    className="flex gap-2"
                    style={{ paddingLeft: item.indent * 14 }}
                  >
                    <span className="shrink-0 font-semibold" aria-hidden="true">
                      {item.marker}
                    </span>
                    <span className="min-w-0 flex-1">
                      <InlineRenderer tokens={parseInlineTokens(item.text)} isMine={isMine} />
                    </span>
                  </li>
                ))}
              </ListTag>
            );
          }
          case 'table':
            return (
              <div
                key={idx}
                role="region"
                tabIndex={0}
                aria-label="Table"
                className="yuki-scroll my-1 overflow-x-auto rounded-[10px]"
                style={{
                  backgroundColor: isMine ? 'rgba(0,0,0,0.16)' : 'var(--fill-secondary)',
                }}
              >
                <table className="w-full border-collapse text-[12px]">
                  <thead>
                    <tr>
                      {block.headers.map((h, ci) => (
                        <th
                          key={ci}
                          scope="col"
                          className="px-2.5 py-1.5 font-semibold"
                          style={{ textAlign: block.alignments[ci] ?? 'left' }}
                        >
                          <InlineRenderer tokens={parseInlineTokens(h)} isMine={isMine} />
                        </th>
                      ))}
                    </tr>
                  </thead>
                  <tbody>
                    {block.rows.map((row, ri) => (
                      <tr key={ri}>
                        {row.map((cell, ci) => (
                          <td
                            key={ci}
                            className="px-2.5 py-1.5"
                            style={{ textAlign: block.alignments[ci] ?? 'left' }}
                          >
                            <InlineRenderer tokens={parseInlineTokens(cell)} isMine={isMine} />
                          </td>
                        ))}
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            );
          case 'paragraph':
            return (
              <p key={idx} className="m-0 whitespace-pre-wrap">
                <InlineRenderer tokens={parseInlineTokens(block.text)} isMine={isMine} />
              </p>
            );
        }
      })}
    </div>
  );
}
