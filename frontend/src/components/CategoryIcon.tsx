import {
  Baby,
  Book,
  Briefcase,
  Car,
  CircleEllipsis,
  Coffee,
  Dumbbell,
  Film,
  Gift,
  GraduationCap,
  HeartPulse,
  House,
  Laptop,
  PawPrint,
  PiggyBank,
  Plane,
  Plug,
  ShoppingBag,
  Smartphone,
  Tag,
  Utensils,
  Wallet,
  type LucideIcon,
} from 'lucide-react';

import type { CategoryIconKey } from '@/api/categories';

/** The contract's fixed set of icons. A key added there fails the typecheck here. */
export const CATEGORY_ICONS: Record<CategoryIconKey, LucideIcon> = {
  home: House,
  utensils: Utensils,
  car: Car,
  plug: Plug,
  'heart-pulse': HeartPulse,
  film: Film,
  'shopping-bag': ShoppingBag,
  'circle-ellipsis': CircleEllipsis,
  briefcase: Briefcase,
  laptop: Laptop,
  gift: Gift,
  'piggy-bank': PiggyBank,
  wallet: Wallet,
  'graduation-cap': GraduationCap,
  plane: Plane,
  baby: Baby,
  'paw-print': PawPrint,
  dumbbell: Dumbbell,
  smartphone: Smartphone,
  book: Book,
  coffee: Coffee,
  tag: Tag,
};

/** Decorative: always shown next to the category's name. */
export function CategoryIcon({ icon, color }: { icon: CategoryIconKey; color: string }) {
  const Icon = CATEGORY_ICONS[icon];
  return (
    <span
      aria-hidden
      // React sets this through the CSSOM, which `style-src 'self'` allows, unlike a style attribute.
      style={{ backgroundColor: color }}
      className="inline-flex size-7 shrink-0 items-center justify-center rounded-full text-white"
    >
      <Icon className="size-4" />
    </span>
  );
}
