import { describe, expect, it } from 'vitest';
import { evaluateRuntimeConfig } from '../config/runtimeConfig';

describe('Desktop & Web Runtime API Configuration', () => {
  it('uses relative paths for standard web builds', () => {
    const cfg = evaluateRuntimeConfig({ isDesktop: false, isDev: false, rawApiBaseUrl: '' });
    expect(cfg.isDesktop).toBe(false);
    expect(cfg.apiBaseUrl).toBe('');
    expect(cfg.configError).toBeNull();
  });

  it('allows relative Vite proxy in desktop development mode', () => {
    const cfg = evaluateRuntimeConfig({ isDesktop: true, isDev: true, rawApiBaseUrl: '' });
    expect(cfg.isDesktop).toBe(true);
    expect(cfg.apiBaseUrl).toBe('');
    expect(cfg.configError).toBeNull();
  });

  it('rejects missing or non-HTTPS/localhost backend URLs in production desktop builds', () => {
    const missing = evaluateRuntimeConfig({ isDesktop: true, isDev: false, rawApiBaseUrl: '' });
    expect(missing.configError).toMatch(/VITE_API_BASE_URL/i);

    const httpUrl = evaluateRuntimeConfig({
      isDesktop: true,
      isDev: false,
      rawApiBaseUrl: 'http://api.learnforge.edu',
    });
    expect(httpUrl.configError).toMatch(/HTTPS/i);

    const localhostUrl = evaluateRuntimeConfig({
      isDesktop: true,
      isDev: false,
      rawApiBaseUrl: 'https://localhost:8081',
    });
    expect(localhostUrl.configError).toMatch(/localhost/i);
  });

  it('accepts a valid hosted HTTPS backend URL in production desktop builds', () => {
    const valid = evaluateRuntimeConfig({
      isDesktop: true,
      isDev: false,
      rawApiBaseUrl: 'https://api.learnforge.edu/',
    });
    expect(valid.configError).toBeNull();
    expect(valid.apiBaseUrl).toBe('https://api.learnforge.edu');
  });
});
