import { clsx, type ClassValue } from 'clsx';
import { twMerge } from 'tailwind-merge';

/** Joins class names and resolves conflicting Tailwind utilities (shadcn/ui convention). */
export function cn(...inputs: ClassValue[]): string {
  return twMerge(clsx(inputs));
}

/** Options of a select. The current value is always offered, also if this version doesn't know it. */
export function withCurrent(options: readonly string[], current: string): readonly string[] {
  return options.includes(current) ? options : [current, ...options];
}
