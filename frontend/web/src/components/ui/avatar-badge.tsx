import { pickAvatarGradient } from '@yuki/core';
import { useEffect, useState } from 'react';
import { fetchSignedMediaUrl, getCachedSignedMediaUrl } from '@/adapters/api.ts';

interface AvatarBadgeProps {
  name: string;
  seed?: string;
  imageUrl?: string | null;
  assetId?: string | null;
  size?: number;
  online?: boolean;
  dotColor?: string;
}

export function AvatarBadge({
  name,
  seed,
  imageUrl,
  assetId,
  size = 48,
  online = false,
  dotColor = 'var(--success)',
}: AvatarBadgeProps) {
  const cached = assetId ? getCachedSignedMediaUrl(assetId) : null;
  const [fetched, setFetched] = useState<{ assetId: string; url: string } | null>(null);
  const [failedUrl, setFailedUrl] = useState<string | null>(null);

  useEffect(() => {
    if (imageUrl || !assetId || cached) return;
    let active = true;
    fetchSignedMediaUrl(assetId)
      .then((res) => {
        if (active) setFetched({ assetId, url: res.thumb || res.url });
      })
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, [assetId, imageUrl, cached]);

  const candidateUrl =
    imageUrl || (assetId && fetched?.assetId === assetId ? fetched.url : null) || cached?.thumb || null;
  const effectiveUrl = candidateUrl && failedUrl !== candidateUrl ? candidateUrl : null;

  const initial = (name.trim().charAt(0) || 'Y').toUpperCase();
  const [start, end] = pickAvatarGradient(seed || name || 'yuki');
  const dotSize = Math.max(11, Math.round(size * 0.24));

  return (
    <div
      className="relative shrink-0 select-none"
      style={{ width: size, height: size }}
    >
      {effectiveUrl ? (
        <img
          src={effectiveUrl}
          alt={name}
          onError={() => setFailedUrl(effectiveUrl)}
          className="size-full rounded-full object-cover"
        />
      ) : (
        <div
          className="flex size-full items-center justify-center rounded-full font-bold text-white"
          style={{
            background: `linear-gradient(135deg, ${start}, ${end})`,
            fontSize: Math.round(size * 0.42),
          }}
        >
          {initial}
        </div>
      )}
      {online ? (
        <span
          aria-hidden="true"
          className="absolute right-0 bottom-0 rounded-full border-2 border-[var(--card-surface)]"
          style={{
            width: dotSize,
            height: dotSize,
            backgroundColor: dotColor,
          }}
        />
      ) : null}
    </div>
  );
}
