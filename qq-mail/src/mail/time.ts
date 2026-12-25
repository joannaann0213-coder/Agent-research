import { MailError } from '../errors.ts';

export const DEFAULT_TIME_ZONE = 'Asia/Shanghai';

export function isTimeZone(value: string): boolean {
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: value });
    return value.length > 0 && value.length < 64;
  } catch {
    return false;
  }
}

/** 给人看的时间：2026-12-24 周四 15:05。 */
export function formatTime(date: Date | null | undefined, timeZone: string): string {
  if (!date || Number.isNaN(date.getTime())) return '时间未知';
  const parts = partsOf(date, timeZone);
  const weekday = new Intl.DateTimeFormat('zh-CN', { timeZone, weekday: 'short' }).format(date);
  return `${parts.year}-${parts.month}-${parts.day} ${weekday} ${parts.hour}:${parts.minute}`;
}

/** 只要日期：2026-12-24。 */
export function formatDay(date: Date, timeZone: string): string {
  const parts = partsOf(date, timeZone);
  return `${parts.year}-${parts.month}-${parts.day}`;
}

function partsOf(date: Date, timeZone: string): Record<string, string> {
  const formatter = new Intl.DateTimeFormat('en-US', {
    timeZone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hourCycle: 'h23',
  });
  return Object.fromEntries(formatter.formatToParts(date).map((part) => [part.type, part.value]));
}

/** 把「2026-12-01」解释成用户所在时区那天的零点；也接受带时刻的 ISO 时间。 */
export function parseDate(input: string, timeZone: string, label: string): Date {
  const value = input.trim().replace(/[/.年月]/g, '-').replace(/日$/, '');
  const match = /^(\d{4})-(\d{1,2})-(\d{1,2})(?:[T\s]+(\d{1,2}):(\d{2})(?::(\d{2}))?)?$/.exec(value);
  if (match) {
    const [year, month, day, hour, minute, second] = match.slice(1).map((part) => Number(part ?? 0)) as [number, number, number, number, number, number];
    const check = new Date(Date.UTC(year, month - 1, day));
    if (check.getUTCMonth() === month - 1 && check.getUTCDate() === day && hour < 24 && minute < 60 && second < 60) {
      return zonedTime(year, month, day, hour, minute, second, timeZone);
    }
  } else if (/^\d{4}-\d{2}-\d{2}T.*(?:Z|[+-]\d{2}:?\d{2})$/i.test(input.trim())) {
    const date = new Date(input.trim());
    if (!Number.isNaN(date.getTime())) return date;
  }
  throw new MailError('invalid_input', `${label}「${input.slice(0, 40)}」看不懂，请写成 2026-12-01 这样的日期。`);
}

function zonedTime(year: number, month: number, day: number, hour: number, minute: number, second: number, timeZone: string): Date {
  const target = Date.UTC(year, month - 1, day, hour, minute, second);
  let guess = target;
  // 迭代两次足以处理夏令时切换
  for (let i = 0; i < 2; i++) {
    const parts = partsOf(new Date(guess), timeZone);
    const shown = Date.UTC(Number(parts.year), Number(parts.month) - 1, Number(parts.day), Number(parts.hour), Number(parts.minute), Number(parts.second));
    guess += target - shown;
  }
  return new Date(guess);
}
