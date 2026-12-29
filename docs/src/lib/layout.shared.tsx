import type { BaseLayoutProps } from 'fumadocs-ui/layouts/shared';
import { appName, gitConfig, qqGroupNumber, telegramUrl } from './shared';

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
        url: '/#qq-group',
        icon: (
          <svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
            <path d="M12.003 2c-2.265 0-4.324.906-5.588 2.49C5.158 6.065 4.94 8.21 5.017 10.37c-.96 1.228-1.787 2.838-1.884 4.185-.064.885.39 1.622.976 1.425.432-.145.936-.882 1.384-1.883.17.905.512 1.747 1.036 2.473-.448.366-.937.756-1.363 1.158-.993.938-.855 1.805-.34 2.156.605.41 2.094.283 3.43-.384.99.514 2.275.814 3.748.814 1.472 0 2.757-.3 3.748-.814 1.335.667 2.824.794 3.43.384.515-.351.653-1.218-.34-2.156-.426-.402-.915-.792-1.363-1.158.524-.726.866-1.568 1.036-2.473.448 1.001.952 1.738 1.384 1.883.586.197 1.04-.54.976-1.425-.097-1.347-.924-2.957-1.884-4.185.077-2.16-.141-4.305-1.398-5.88C16.327 2.906 14.268 2 12.003 2Z" />
          </svg>
        ),
      },
    ],
  };
}
