import { notFound } from "next/navigation";
import { PlaceProposalAdmin } from "@/components/place-proposal-admin";

export const metadata = { title: "Review place proposals · VibeSocial" };

export default function Page() {
  if (process.env.NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW !== "1") notFound();
  return <PlaceProposalAdmin />;
}
