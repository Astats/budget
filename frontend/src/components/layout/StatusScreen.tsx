import { FullScreen } from './FullScreen';

/** One line instead of a page, such as "Loading…". */
export function StatusScreen({ text }: { text: string }) {
  return (
    <FullScreen>
      <p role="status" className="text-center">
        {text}
      </p>
    </FullScreen>
  );
}
