import { toggleTheme, useTheme } from '../theme.js'
import Icon from './Icon.jsx'
import './theme-toggle.css'

/**
 * 라이트·다크 바꾸기 토글. 알약 모양 트랙 위로 동그란 손잡이가 좌(라이트, 해) ↔ 우(다크, 달)로 미끄러지고,
 * 손잡이 반대편 빈자리에 LIGHT / DARK 글자가 보여요.
 */
export default function ThemeToggle({ className = '' }) {
  const dark = useTheme() === 'dark'
  return (
    <button
      type="button"
      role="switch"
      aria-checked={dark}
      className={`theme-toggle${dark ? ' is-dark' : ''}${className ? ` ${className}` : ''}`}
      onClick={toggleTheme}
      aria-label="다크 모드"
      title={dark ? '라이트 모드로' : '다크 모드로'}
    >
      <span className="theme-toggle-track" aria-hidden="true">
        <span className="theme-toggle-text is-light">LIGHT</span>
        <span className="theme-toggle-text is-dark">DARK</span>
        <span className="theme-toggle-knob">
          <span className="theme-toggle-icon is-sun"><Icon name="sun" size={14} /></span>
          <span className="theme-toggle-icon is-moon"><Icon name="moon" size={13} /></span>
        </span>
      </span>
    </button>
  )
}
