// @ts-check
import { defineConfig } from 'astro/config';
import tailwindcss from '@tailwindcss/vite';
import fumadocs from '@fumadocs/astro';

const GFM_ALERT_TYPES = {
  NOTE: 'info',
  TIP: 'idea',
  IMPORTANT: 'info',
  WARNING: 'warning',
  CAUTION: 'error',
};

const gfmAlertsPlugin = {
  name: 'gfm-alerts',
  /** @param {any} node @param {any} ctx */
  blockquote(node, ctx) {
    const first = node.children?.[0];
    if (first?.type !== 'paragraph') return;
    const textNode = first.children?.[0];
    if (textNode?.type !== 'text') return;

    const match = textNode.value.match(/^\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\](?:\r?\n|$)/i);
    if (!match) return;

    const key = match[1].toUpperCase();
    const calloutType = GFM_ALERT_TYPES[/** @type {keyof typeof GFM_ALERT_TYPES} */ (key)];
    const restText = textNode.value.slice(match[0].length);

    const restChildren = [...first.children.slice(1)];
    if (restText) {
      restChildren.unshift({ ...textNode, value: restText });
    }
    const descriptionNodes = [];
    if (restChildren.length > 0) {
      descriptionNodes.push({ ...first, children: restChildren });
    }
    descriptionNodes.push(...node.children.slice(1));

    ctx.replaceNode(node, {
      type: 'mdxJsxFlowElement',
      name: 'CalloutContainer',
      attributes: [{ type: 'mdxJsxAttribute', name: 'type', value: calloutType }],
      children: [
        {
          type: 'mdxJsxFlowElement',
          name: 'CalloutDescription',
          attributes: [],
          children: descriptionNodes,
        },
      ],
    });
  },
};

export default defineConfig({
  site: 'https://veladl.koft.dev',
  integrations: [
    fumadocs({
      components: './src/components/mdx.tsx',
      collections: {
        docs: {
          dir: 'content/docs',
          mdastPlugins: [gfmAlertsPlugin],
        },
      },
    }),
  ],
  vite: {
    plugins: [tailwindcss()],
  },
});
