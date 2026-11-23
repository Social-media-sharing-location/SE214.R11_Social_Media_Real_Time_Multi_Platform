"use client";
import Link from "next/link";
import { useEffect, useState } from "react";
import { Button } from "./ui/button";
import { PostCard } from "./post-card";
import { useSocial } from "./social-provider";
import { POST_ACCESS_DENIED_MESSAGE, mapProfileError } from "@/lib/profile-contract";

/**
 * AC3 / AT-08: a direct `/post/[id]` view of a FRIENDS post by a non-friend, friend, or guest
 * answers `404 RESOURCE_NOT_FOUND` (`PlaceLinkedPostService.read`). That is a permanent denial,
 * not a transient failure — it must never render the cached `PostCard` or offer a Retry loop.
 */
function isDenied(error: unknown) {
  const status = (error as { status?: unknown } | null)?.status;
  return status === 403 || status === 404;
}

export function PostDetail({ id }: { id: string }) {
  const { posts, loadPost } = useSocial();
  const [state, setState] = useState({ id: "", attempt: -1, error: "", denied: false });
  const [retry, setRetry] = useState(0);
  useEffect(() => {
    let active = true;
    loadPost(id).then(() => { if (active) setState({ id, attempt: retry, error: "", denied: false }); })
      .catch((cause) => {
        if (!active) return;
        setState({ id, attempt: retry, error: mapProfileError(cause, "post-access"), denied: isDenied(cause) });
      });
    return () => { active = false; };
  }, [id, loadPost, retry]);
  if (state.id !== id || state.attempt !== retry) return <p role="status">Loading post…</p>;
  if (state.denied) {
    return (
      <div className="empty-state post-access-denied" role="status">
        <h2>Bài viết không khả dụng</h2>
        <p>{POST_ACCESS_DENIED_MESSAGE}</p>
        <Link className="primary-btn" href="/">
          Quay lại bảng tin
        </Link>
      </div>
    );
  }
  if (state.error) {
    return (
      <div className="empty-state">
        <p role="alert">{state.error}</p>
        <Button onClick={() => setRetry((value) => value + 1)}>Retry</Button>
        <Link className="back-link" href="/">Quay lại bảng tin</Link>
      </div>
    );
  }
  const post = posts.find((p) => p.id === id);
  return post ? (
    <PostCard key={post.id} post={post} />
  ) : (
    <div className="empty-state">
      <h2>Post not found</h2>
      <p>This post was deleted or is not available to your account.</p>
      <Link className="primary-btn" href="/">
        Return to feed
      </Link>
    </div>
  );
}
