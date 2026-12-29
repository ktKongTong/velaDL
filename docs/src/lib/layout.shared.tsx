import type { BaseLayoutProps } from 'fumadocs-ui/layouts/shared';
import { appName, gitConfig, qqGroupNumber, qqGroupUrl, telegramUrl } from './shared';

export function baseOptions(): BaseLayoutProps {
  return {
    nav: {
      // JSX supported
      title: appName,
    },
    githubUrl: `https://github.com/${gitConfig.user}/${gitConfig.repo}`,
    links: [
      {
        type: 'icon',
        label: 'Telegram',
        text: 'Telegram',
        url: telegramUrl,
        external: true,
        icon: (
          <svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
            <path d="M21.944 4.212a1.2 1.2 0 0 0-1.26-.166L2.99 11.498a1.15 1.15 0 0 0 .062 2.15l4.41 1.482 1.716 5.29a1.1 1.1 0 0 0 1.823.43l2.536-2.463 4.41 3.214a1.2 1.2 0 0 0 1.883-.72l3.15-15.426a1.2 1.2 0 0 0-.036-1.243Zm-4.38 3.635-7.614 6.89a.75.75 0 0 0-.23.412l-.35 2.14-.978-3.016 9.172-6.426Z" />
          </svg>
        ),
      },
      {
        type: 'icon',
        label: `QQ 群 ${qqGroupNumber}`,
        text: `QQ 群 ${qqGroupNumber}`,
        url: qqGroupUrl,
        external: true,
        icon: (
          <svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
            <path d="M21.395 15.035a40 40 0 0 0-.803-2.264l-1.079-2.695c.001-.032.014-.562.014-.836C19.526 4.632 17.351 0 12 0S4.474 4.632 4.474 9.241c0 .274.013.804.014.836l-1.08 2.695a39 39 0 0 0-.802 2.264c-1.021 3.283-.69 4.643-.438 4.673.54.065 2.103-2.472 2.103-2.472 0 1.469.756 3.387 2.394 4.771-.612.188-1.363.479-1.845.835-.434.32-.379.646-.301.778.343.578 5.883.369 7.482.189 1.6.18 7.14.389 7.483-.189.078-.132.132-.458-.301-.778-.483-.356-1.233-.646-1.846-.836 1.637-1.384 2.393-3.302 2.393-4.771 0 0 1.563 2.537 2.103 2.472.251-.03.581-1.39-.438-4.673" />
          </svg>
        ),
      },
    ],
  };
}
