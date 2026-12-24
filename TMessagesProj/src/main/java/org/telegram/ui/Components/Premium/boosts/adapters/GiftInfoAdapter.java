package org.telegram.ui.Components.Premium.boosts.adapters;

import static org.telegram.tgnet.TLRPC.TL_payments_checkedGiftCode.NO_USER_ID;

import android.content.Context;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.Premium.boosts.BoostDialogs;
import org.telegram.ui.Components.Premium.boosts.cells.ActionBtnCell;
import org.telegram.ui.Components.Premium.boosts.cells.HeaderCell;
import org.telegram.ui.Components.Premium.boosts.cells.LinkCell;
import org.telegram.ui.Components.Premium.boosts.cells.TableCell;
import org.telegram.ui.Components.Premium.boosts.cells.TextInfoCell;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.DialogsActivity;

import java.util.Date;

public abstract class GiftInfoAdapter extends RecyclerListView.SelectionAdapter {

    public static final int
            HOLDER_TYPE_HEADER = 0,
            HOLDER_TYPE_LINK = 1,
            HOLDER_TYPE_TABLE = 2,
            HOLDER_TYPE_TEXT = 3,
            HOLDER_TYPE_BUTTON = 4,
            HOLDER_TYPE_EMPTY = 5;

    private final Theme.ResourcesProvider resourcesProvider;
    private boolean isUnused;
    private BaseFragment baseFragment;
    private TLRPC.TL_payments_checkedGiftCode giftCode;
    private String slug;

    public GiftInfoAdapter(Theme.ResourcesProvider resourcesProvider) {
        this.resourcesProvider = resourcesProvider;
    }

    public void init(BaseFragment baseFragment, TLRPC.TL_payments_checkedGiftCode giftCode, String slug, FrameLayout container) {
        this.isUnused = giftCode.used_date == 0;
        this.baseFragment = baseFragment;
        this.giftCode = giftCode;
        this.slug = slug;
    }

    @Override
    public boolean isEnabled(RecyclerView.ViewHolder holder) {
        return false;
    }

    @Override
    public int getItemViewType(int position) {
        switch (position) {
            case 0:
                return HOLDER_TYPE_HEADER;
            case 1:
                return HOLDER_TYPE_LINK;
            case 2:
                return HOLDER_TYPE_TABLE;
            case 3:
                return HOLDER_TYPE_TEXT;
            case 4:
                return HOLDER_TYPE_BUTTON;
        }
        return HOLDER_TYPE_EMPTY;
    }

    protected abstract void dismiss();


    protected abstract void onObjectClicked(TLObject object);

    protected abstract void onHiddenLinkClicked();

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view;
        Context context = parent.getContext();
        switch (viewType) {
            default:
            case HOLDER_TYPE_HEADER:
                view = new HeaderCell(context, resourcesProvider);
                break;
            case HOLDER_TYPE_LINK:
                view = new LinkCell(context, baseFragment, resourcesProvider);
                break;
            case HOLDER_TYPE_TABLE:
                view = new TableCell(context, resourcesProvider);
                break;
            case HOLDER_TYPE_TEXT:
                view = new TextInfoCell(context, resourcesProvider);
                break;
            case HOLDER_TYPE_BUTTON:
                view = new ActionBtnCell(context, resourcesProvider);
                view.setPadding(0, 0, 0, AndroidUtilities.dp(14));
                break;
            case HOLDER_TYPE_EMPTY:
                view = new View(context);
        }
        view.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return new RecyclerListView.Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        final int viewType = holder.getItemViewType();
        switch (viewType) {
            case HOLDER_TYPE_HEADER: {
                HeaderCell cell = (HeaderCell) holder.itemView;
                if (isUnused) {
                    cell.setGiftLinkText();
                } else {
                    cell.setUsedGiftLinkText();
                }
                if (isUnused && giftCode.to_id == NO_USER_ID && (giftCode.from_id != null || giftCode.via_giveaway || giftCode.boost != null)) {
                    cell.setUnclaimedText();
                } else if (isUnused && giftCode.boost != null) {
                    TLRPC.User recipient = baseFragment.getMessagesController().getUser(giftCode.to_id);
                    if (recipient != null) {
                        cell.setGiftLinkToUserText(recipient, this::onObjectClicked);
                    }
                }
                break;
            }
            case HOLDER_TYPE_LINK: {
                LinkCell cell = (LinkCell) holder.itemView;
                if (TextUtils.isEmpty(slug)) {
                    cell.hideSlug(this::onHiddenLinkClicked);
                } else {
                    cell.setSlug(slug);
                }
                break;
            }
            case HOLDER_TYPE_TABLE: {
                TableCell cell = (TableCell) holder.itemView;
                cell.setData(giftCode, baseFragment.getMessagesController(), this::onObjectClicked);
                break;
            }
            case HOLDER_TYPE_TEXT: {
                TextInfoCell cell = (TextInfoCell) holder.itemView;
                cell.setTextGravity(Gravity.CENTER);
                ThemeBind.textColor(cell.getTextView(), Theme.key_windowBackgroundWhiteBlackText);
                cell.setTopPadding(14);
                cell.setBottomPadding(15);

                if (giftCode.boost != null) {
                    if (slug == null || slug.isEmpty()) {
                        //not activated link
                        cell.setText(LocaleController.getString(R.string.BoostingLinkNotActivated));
                    } else {
                        //activated link
                        cell.setFixedSize(14);
                        cell.setText(null);
                    }
                    return;
                }

                if (isUnused && !TextUtils.isEmpty(slug)) {
                    SpannableStringBuilder text = AndroidUtilities.replaceSingleTag(
                            giftCode.to_id == NO_USER_ID ?
                                    LocaleController.getString(R.string.BoostingSendLinkToAnyone)
                                    : LocaleController.getString(R.string.BoostingSendLinkToFriends),
                            Theme.key_chat_messageLinkIn, 0,
                            this::share,
                            resourcesProvider
                    );
                    cell.setText(text);
                } else if (!isUnused) {
                    Date date = new Date(giftCode.used_date * 1000L);
                    String monthTxt = LocaleController.getInstance().getFormatterYear().format(date);
                    String timeTxt = LocaleController.getInstance().getFormatterDay().format(date);
                    String fullDateStr = LocaleController.formatString("formatDateAtTime", R.string.formatDateAtTime, monthTxt, timeTxt);
                    SpannableStringBuilder text = new SpannableStringBuilder(LocaleController.formatString("BoostingUsedLinkDate", R.string.BoostingUsedLinkDate, fullDateStr));
                    if (giftCode.from_id == null && !TextUtils.isEmpty(slug)) {
                        text.append("\n").append(AndroidUtilities.replaceSingleTag("**" + LocaleController.getString(R.string.ShareLink) + "**", Theme.key_chat_messageLinkIn, 0, this::share, resourcesProvider));
                    }
                    cell.setText(text);
                } else {
                    cell.setText(null);
                }
                break;
            }
            case HOLDER_TYPE_BUTTON: {
                ActionBtnCell cell = (ActionBtnCell) holder.itemView;
                cell.setCloseStyle();
                cell.setOnClickListener(v -> dismiss());
                break;
            }
            default: {

            }
        }
    }

    private void share() {
        if (TextUtils.isEmpty(slug)) {
            return;
        }
        final String slugLink = "https://t.me/giftcode/" + slug;
        Bundle args = new Bundle();
        args.putBoolean("onlySelect", true);
        args.putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_FORWARD);
        final int account = baseFragment.getCurrentAccount();
        DialogsActivity dialogFragment = new DialogsActivity(args);
        dialogFragment.setCurrentAccount(account);
        dialogFragment.setDelegate((fragment1, dids, message, param, notify, scheduleDate, scheduleRepeatPeriod, topicsFragment) -> {
            long did = 0;
            for (int a = 0; a < dids.size(); a++) {
                did = dids.get(a).dialogId;
                SendMessagesHelper.getInstance(account).sendMessage(SendMessagesHelper.SendMessageParams.of(slugLink, did, null, null, null, true, null, null, null, true, 0, 0, null, false));
            }
            fragment1.finishFragment();
            if (did != 0) {
                BoostDialogs.showGiftLinkForwardedBulletin(account, did);
            }
            return true;
        });
        baseFragment.presentFragment(dialogFragment);
        dismiss();
    }

    @Override
    public int getItemCount() {
        return 5;
    }
}
