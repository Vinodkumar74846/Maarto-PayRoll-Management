import { useEffect, useRef, useState } from "react";

const photos: [number, string][] = [
  [1, "Maarto reception decorated with orange, white and green balloons"],
  [2, "Balloon arch at the office entrance"],
  [3, "Reception lounge ready for the launch"],
  [5, "Maarto mascot and wordmark on the office wall"],
  [10, "Guest seating and workstations"],
  [11, "Guests at the opening ceremony"],
  [8, "Welcome desk with balloons and flowers"],
  [4, "Maarto team gathered at the launch"],
  [6, "Maarto feature wall and floral display"],
  [7, "Office corridor with orange stripes on glass doors"],
  [12, "Guests presenting flowers at the launch"],
  [9, "Opening ribbon across the Maarto entrance"],
];
const perFrame = 4;
const frameCount = Math.ceil(photos.length / perFrame);
const frame = (index: number) => photos.slice(index * perFrame, (index + 1) * perFrame);

export default function Gallery() {
  const [index, setIndex] = useState(0);
  const [paused, pause] = useState(() => matchMedia("(prefers-reduced-motion: reduce)").matches);
  const [ready, setReady] = useState(false);
  const touch = useRef<number | null>(null);
  const next = (index + 1) % frameCount;
  function move(step: number) {
    pause(true);
    setIndex(i => (i + step + frameCount) % frameCount);
  }
  useEffect(() => {
    if (paused || !ready) return;
    const timer = window.setTimeout(() => setIndex(next), 5500);
    return () => clearTimeout(timer);
  }, [paused, ready, next]);

  return (
    <section className="gallery" aria-label="Maarto office launch" aria-roledescription="carousel"
      onKeyDown={e => {
        if (e.key === "ArrowLeft") move(-1);
        if (e.key === "ArrowRight") move(1);
      }}>
      <div className="gallery-frame" onTouchStart={e => { touch.current = e.touches[0].clientX; }}
        onTouchEnd={e => {
          if (touch.current === null) return;
          const distance = e.changedTouches[0].clientX - touch.current;
          if (Math.abs(distance) > 45) move(distance < 0 ? 1 : -1);
          touch.current = null;
        }}>
        <div className="gallery-grid" key={index}>
          {frame(index).map(([id, description]) => (
            <img key={id} src={"/assets/gallery/" + id + ".webp"} alt={description}
              onLoad={() => setReady(true)} onError={() => setReady(true)} />
          ))}
        </div>
        <img className="gallery-logo" src="/icons/maarto-mark.png" alt="" />
        {ready && !paused && frame(next).map(([id]) => (
          <img key={id} hidden src={"/assets/gallery/" + id + ".webp"} alt="" fetchPriority="low" />
        ))}
      </div>
      <div className="gallery-controls">
        <button type="button" aria-label={paused ? "Play slideshow" : "Pause slideshow"} onClick={() => pause(!paused)}>
          <i className={paused ? "bi bi-play-fill" : "bi bi-pause-fill"} />
        </button>
        <span aria-live={paused ? "polite" : "off"}>{String(index + 1).padStart(2, "0")} / {frameCount}</span>
        <button type="button" aria-label="Previous frame" onClick={() => move(-1)}><i className="bi bi-arrow-left" /></button>
        <button type="button" aria-label="Next frame" onClick={() => move(1)}><i className="bi bi-arrow-right" /></button>
      </div>
    </section>
  );
}
