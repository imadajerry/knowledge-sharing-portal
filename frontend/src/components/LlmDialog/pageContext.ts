/** Removes the hidden "[System: User is currently viewing …]" hint the chat adds to a question. */
export function withoutPageContext(content: string): string {
  return content.replace(/^\[System: .*?\]\n/, '');
}
