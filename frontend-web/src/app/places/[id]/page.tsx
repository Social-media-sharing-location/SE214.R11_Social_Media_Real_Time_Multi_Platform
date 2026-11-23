export const metadata = { title: "Địa điểm · VibeSocial" };

import { decodeRoute } from "@/lib/route";
import { PlaceDetail } from "@/components/place-detail";

export default async function Page({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const { id } = await params;
  return <PlaceDetail id={decodeRoute(id)} />;
}
