/* Presentation · answer formatting · render validated text and internal place links. */

import Link from "next/link";
import type { ReactNode } from "react";
import { isPlaceHref } from "@/lib/chatbot-contract";
import styles from "./assistant.module.css";

type Bullet = { text: string; children: string[] };
type Block = { paragraph: string } | { bullets: Bullet[] };
// Matches "- Cafe". Skips "Cafe".
const BULLET_LINE = /^(\s*)[-+*]\s+(\S.*)$/;
// Matches LF and CRLF. Skips a lone CR.
const LINE_BREAK = /\r?\n/;
// Matches an escaped "*" in a label. Skips a plain "*".
const ESCAPED_LABEL_MARKER = /\\([\[\]*_`~\\])/g;
// Matches "**Cafe**" or "[Cafe](/places/cafe)". Skips a bare "[Cafe]".
const INLINE_TOKEN = /\*\*(?=\S)([\s\S]+?)(?<=\S)\*\*|(!?)\[((?:\\.|[^\[\]\\\n])*)\]\(((?:[^()\n]|\([^()\n]*\))*)\)/g;

function blocks(text: string): Block[] {
  const result: Block[] = [];
  let paragraph: string[] = [];
  let list: Bullet[] | undefined;
  let rootIndent = 0;

  function flushParagraph() {
    if (paragraph.length) result.push({ paragraph: paragraph.join("\n") });
    paragraph = [];
  }

  for (const line of text.split(LINE_BREAK)) {
    const bullet = BULLET_LINE.exec(line);
    if (!line.trim()) {
      flushParagraph();
    } else if (bullet) {
      const [, indent, content] = bullet;
      flushParagraph();
      if (!list) {
        list = [];
        rootIndent = indent.length;
        result.push({ bullets: list });
      }
      const parent = list.at(-1);
      if (indent.length > rootIndent && parent) parent.children.push(content);
      else {
        rootIndent = indent.length;
        list.push({ text: content, children: [] });
      }
    } else {
      list = undefined;
      paragraph.push(line);
    }
  }
  flushParagraph();
  return result;
}

function unescapeLabel(label: string): string {
  return label.replace(ESCAPED_LABEL_MARKER, "$1");
}

function inline(text: string, allowLinks = true): ReactNode[] {
  const output: ReactNode[] = [];
  let offset = 0;
  for (const match of text.matchAll(INLINE_TOKEN)) {
    const [token, bold, image, label, href] = match;
    const start = match.index;
    output.push(unescapeLabel(text.slice(offset, start)));
    offset = start + token.length;
    if (bold !== undefined) output.push(<strong key={start}>{inline(bold, allowLinks)}</strong>);
    else if (allowLinks && !image && isPlaceHref(href)) output.push(<Link key={start} href={href}>{inline(label, false)}</Link>);
    else output.push(unescapeLabel(label));
  }
  output.push(unescapeLabel(text.slice(offset)));
  return output;
}

// Only these elements can be emitted. The model's labels and all other input stay React text nodes.
export function AnswerMarkdown({ text }: { text: string }) {
  return <div className={styles.markdown}>{blocks(text).map((block, index) => (
    "paragraph" in block ? <p key={index}>{inline(block.paragraph)}</p> : (
      <ul key={index}>{block.bullets.map((bullet, position) => (
        <li key={position}>
          {inline(bullet.text)}
          {bullet.children.length > 0 && <ul>{bullet.children.map((child, item) => (
            <li key={item}>{inline(child)}</li>
          ))}</ul>}
        </li>
      ))}</ul>
    )
  ))}</div>;
}
