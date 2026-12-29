import type { BaseLayoutProps } from 'fumadocs-ui/layouts/shared';
import { appName, gitConfig, telegramUrl } from './shared';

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
    ],
  };
}
