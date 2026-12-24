package org.telegram.ui.Components.Premium.boosts;

import static org.telegram.messenger.LocaleController.formatPluralStringComma;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Canvas;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_stars;
import org.telegram.tgnet.tl.TL_stories;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.BottomSheetWithRecyclerListView;
import org.telegram.ui.Components.Bulletin;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.FireworksOverlay;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Premium.boosts.adapters.BoostAdapter;
import org.telegram.ui.Components.Premium.boosts.cells.ActionBtnCell;
import org.telegram.ui.Components.Premium.boosts.cells.AddChannelCell;
import org.telegram.ui.Components.Premium.boosts.cells.BaseCell;
import org.telegram.ui.Components.Premium.boosts.cells.DateEndCell;
import org.telegram.ui.Components.Premium.boosts.cells.ParticipantsTypeCell;
import org.telegram.ui.Components.Premium.boosts.cells.BoostTypeCell;
import org.telegram.ui.Components.Premium.boosts.cells.StarGiveawayOptionCell;
import org.telegram.ui.Components.Premium.boosts.cells.SwitcherCell;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.Premium.boosts.adapters.BoostAdapter.Item;
import org.telegram.ui.LaunchActivity;
import org.telegram.ui.Stars.StarsController;
import org.telegram.ui.Stars.StarsIntroActivity;

import java.util.ArrayList;
import java.util.List;

public class BoostViaGiftsBottomSheet extends BottomSheetWithRecyclerListView implements NotificationCenter.NotificationCenterDelegate {

    private static final int BOTTOM_HEIGHT_DP = 68;

    public interface ActionListener {
        void onAddChat(List<TLObject> chats);

        void onSelectCountries(List<TLObject> countries);
    }

    private final ArrayList<Item> items = new ArrayList<>();
    private final TLRPC.Chat currentChat;
    private final List<TLObject> selectedChats = new ArrayList<>();
    private final List<TLObject> selectedCountries = new ArrayList<>();
    private BoostAdapter adapter;
    private int selectedParticipantsType = ParticipantsTypeCell.TYPE_ALL;
    private boolean starOptionsExpanded;
    private long selectedEndDate = BoostDialogs.getThreeDaysAfterToday();
    private int selectedStarsSliderIndex = 2;
    private long selectedStars;
    private ActionBtnCell actionBtn;
    private ActionListener actionListener;
    private int top;
    private Runnable onCloseClick;
    private final TL_stories.TL_prepaidStarsGiveaway prepaidGiveaway;
    private String additionalPrize = "";
    private boolean isAdditionalPrizeSelected;
    private boolean isShowWinnersSelected = true;
    private final Runnable hideKeyboardRunnable = () -> AndroidUtilities.hideKeyboard(recyclerListView);

    public BoostViaGiftsBottomSheet(BaseFragment fragment, boolean needFocus, boolean hasFixedSize, long dialogId, TL_stories.TL_prepaidStarsGiveaway prepaidGiveaway) {
        super(fragment, needFocus, hasFixedSize);
        this.prepaidGiveaway = prepaidGiveaway;
        this.topPadding = 0.15f;
        setApplyTopPadding(false);
        setApplyBottomPadding(false);
        useBackgroundTopPadding = false;
        backgroundPaddingLeft = 0;
        updateTitle();
        ((ViewGroup.MarginLayoutParams) actionBar.getLayoutParams()).leftMargin = 0;
        ((ViewGroup.MarginLayoutParams) actionBar.getLayoutParams()).rightMargin = 0;
        DefaultItemAnimator itemAnimator = new DefaultItemAnimator();
        itemAnimator.setDurations(350);
        itemAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        itemAnimator.setDelayAnimations(false);
        itemAnimator.setSupportsChangeAnimations(false);
        recyclerListView.setItemAnimator(itemAnimator);
        recyclerListView.setPadding(backgroundPaddingLeft, 0, backgroundPaddingLeft, AndroidUtilities.dp(BOTTOM_HEIGHT_DP));
        recyclerListView.setOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                    AndroidUtilities.hideKeyboard(recyclerView);
                }
            }
        });
        recyclerListView.setOnItemClickListener((view, position) -> {
            if (view instanceof SwitcherCell) {
                SwitcherCell cell = ((SwitcherCell) view);
                int type = cell.getType();
                boolean isChecked = !cell.isChecked();
                cell.setChecked(isChecked);
                if (type == SwitcherCell.TYPE_WINNERS) {
                    isShowWinnersSelected = isChecked;
                    updateRows(false, false);
                } else if (type == SwitcherCell.TYPE_ADDITION_PRIZE) {
                    cell.setDivider(isChecked);
                    isAdditionalPrizeSelected = isChecked;
                    updateRows(false, false);
                    adapter.notifyAdditionalPrizeItem(isChecked);
                    adapter.notifyAllVisibleTextDividers();
                    if (!isAdditionalPrizeSelected) {
                        AndroidUtilities.runOnUIThread(hideKeyboardRunnable, 250);
                    } else {
                        AndroidUtilities.cancelRunOnUIThread(hideKeyboardRunnable);
                    }
                }
            }
            if (view instanceof BaseCell && !(view instanceof BoostTypeCell)) {
                ((BaseCell) view).markChecked(recyclerListView);
            }
            if (view instanceof ParticipantsTypeCell) {
                int tmpParticipantsType = ((ParticipantsTypeCell) view).getSelectedType();
                if (selectedParticipantsType == tmpParticipantsType) {
                    if (actionListener != null) {
                        actionListener.onSelectCountries(selectedCountries);
                    }
                }
                selectedParticipantsType = tmpParticipantsType;
                updateRows(false, false);
            } else if (view instanceof DateEndCell) {
                BoostDialogs.showDatePicker(fragment.getContext(), selectedEndDate, (notify, timeSec, scheduleRepeatPeriod) -> {
                    selectedEndDate = timeSec * 1000L;
                    updateRows(false, true);
                }, resourcesProvider);
            } else if (view instanceof AddChannelCell) {
                if (actionListener != null) {
                    actionListener.onAddChat(selectedChats);
                }
            } else if (view instanceof StarGiveawayOptionCell) {
                StarGiveawayOptionCell cell = (StarGiveawayOptionCell) view;
                TL_stars.TL_starsGiveawayOption option = cell.getOption();
                if (option != null) {
                    selectedStars = option.stars;
                    updateRows(true, true);
                    updateActionButton(true);
                    updateTitle();
                }
                return;
            } else if (view instanceof StarsIntroActivity.ExpandView) {
                starOptionsExpanded = true;
                updateRows(true, true);
            }
        });
        this.currentChat = MessagesController.getInstance(currentAccount).getChat(-dialogId);
        this.adapter.setItems(currentChat, items, recyclerListView, sliderIndex -> {
            selectedStarsSliderIndex = sliderIndex;
            actionBtn.updateCounter(getSelectedSliderValueWithBoosts());
            updateRows(true, true);
            adapter.updateBoostCounter(getSelectedSliderValueWithBoosts());
        }, deletedChat -> {
            selectedChats.remove(deletedChat);
            updateRows(true, true);
        }, text -> {
            additionalPrize = text;
            updateRows(false, false);
            updateRows(true, true);
        });
        updateRows(false, false);
        actionBtn = new ActionBtnCell(getContext(), resourcesProvider);
        actionBtn.setOnClickListener(v -> {
            if (actionBtn.isLoading()) {
                return;
            }
            if (isPreparedGiveaway()) {
                final long stars = prepaidGiveaway.stars;
                BoostDialogs.showStartGiveawayDialog(() -> {
                    int dateInt = BoostRepository.prepareServerDate(selectedEndDate);
                    boolean onlyNewSubscribers = selectedParticipantsType == ParticipantsTypeCell.TYPE_NEW;
                    actionBtn.updateLoading(true);
                    BoostRepository.launchPreparedGiveaway(prepaidGiveaway, selectedChats, selectedCountries, currentChat, dateInt, onlyNewSubscribers, isShowWinnersSelected, isAdditionalPrizeSelected, additionalPrize,
                            result -> {
                                dismiss();
                                final BaseFragment lastFragment = LaunchActivity.getSafeLastFragment();
                                if (lastFragment != null) {
                                    final ChatActivity chatActivity = ChatActivity.of(dialogId);
                                    chatActivity.whenFullyVisible(() -> {
                                        BulletinFactory.of(chatActivity)
                                            .createSimpleBulletin(R.raw.stars_topup, getString(R.string.StarsGiveawaySentPopup), AndroidUtilities.replaceTags(LocaleController.formatPluralStringComma("StarsGiveawaySentPopupInfo", (int) stars)))
                                            .show(true);
                                    });
                                    lastFragment.presentFragment(chatActivity);
                                }
                            }, error -> {
                                actionBtn.updateLoading(false);
                                BoostDialogs.showToastError(getContext(), error);
                            });
                });
                return;
            }
            Activity activity = AndroidUtilities.findActivity(getContext());
            if (activity == null) activity = LaunchActivity.instance;
            if (activity == null || activity.isFinishing()) return;

            final TL_stars.TL_starsGiveawayOption option = getSelectedStarsOption();
            final int users = getSelectedSliderValue();
            if (option == null) return;

            actionBtn.button.setLoading(true);
            final boolean onlyNewSubscribers = selectedParticipantsType == ParticipantsTypeCell.TYPE_NEW;
            StarsController.getInstance(currentAccount).buyGiveaway(
                activity,
                currentChat,
                selectedChats,
                option,
                users,
                selectedCountries,
                BoostRepository.prepareServerDate(selectedEndDate),
                isShowWinnersSelected,
                onlyNewSubscribers,
                isAdditionalPrizeSelected, additionalPrize,
                (success, error) -> {
                    actionBtn.button.setLoading(false);
                    if (getContext() == null) return;
                    BaseFragment lastFragment = LaunchActivity.getSafeLastFragment();
                    FireworksOverlay fireworksOverlay = LaunchActivity.instance.getFireworksOverlay();
                    if (lastFragment == null) return;
                    if (success) {
                        dismiss();
                        ChatActivity chatActivity = ChatActivity.of(-currentChat.id);
                        lastFragment.presentFragment(chatActivity);
                        lastFragment.whenFullyVisible(() -> {
                            BulletinFactory.of(chatActivity)
                            .createSimpleBulletin(
                                R.raw.stars_send,
                                getString(R.string.StarsGiveawaySentPopup),
                                AndroidUtilities.replaceTags(formatPluralStringComma("StarsGiveawaySentPopupInfo", (int) option.stars))
                            )
                            .setDuration(Bulletin.DURATION_PROLONG)
                            .show(true);
                        });
                        if (fireworksOverlay != null) {
                            fireworksOverlay.start(true);
                        }
                    } else if (error != null) {
                        dismiss();
                        BulletinFactory.of(lastFragment).createSimpleBulletin(R.raw.error, LocaleController.formatString(R.string.UnknownErrorCode, error)).show();
                    }
                }
            );
        });
        updateActionButton(false);
        containerView.addView(actionBtn, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, BOTTOM_HEIGHT_DP, Gravity.BOTTOM, 0, 0, 0, 0));
        NotificationCenter.getInstance(currentAccount).addWeakObserver(this, NotificationCenter.starGiveawayOptionsLoaded);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.starGiveawayOptionsLoaded) {
            if (recyclerListView != null && recyclerListView.isAttachedToWindow()) {
                updateRows(true, true);
            }
        }
    }

    @Override
    protected boolean needPaddingShadow() {
        return false;
    }

    public void setOnCloseClick(Runnable onCloseClick) {
        this.onCloseClick = onCloseClick;
    }

    @Override
    public void dismiss() {
        if (onCloseClick != null) {
            onCloseClick.run();
        }
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.starGiveawayOptionsLoaded);
    }

    private void updateActionButton(boolean animated) {
        actionBtn.setStartGiveAwayStyle(isPreparedGiveaway() ? prepaidGiveaway.quantity : getSelectedSliderValueWithBoosts(), animated);
    }

    public void setActionListener(ActionListener actionListener) {
        this.actionListener = actionListener;
    }

    @Override
    protected void onPreDraw(Canvas canvas, int top, float progressToFullView) {
        this.top = top;
    }

    public int getTop() {
        return Math.max(-AndroidUtilities.dp(16), top - (actionBar.getVisibility() == View.VISIBLE ? (AndroidUtilities.statusBarHeight + AndroidUtilities.dp(16)) : 0));
    }

    private int getSelectedSliderValue() {
        final List<Integer> values = getSliderValues();
        if (selectedStarsSliderIndex < 0 || selectedStarsSliderIndex >= values.size())
            selectedStarsSliderIndex = 0;
        if (selectedStarsSliderIndex >= values.size())
            return 0;
        return values.get(selectedStarsSliderIndex);
    }

    private int getSelectedSliderValueWithBoosts() {
        TL_stars.TL_starsGiveawayOption selectedGiveawayOption = getSelectedStarsOption();
        return (selectedGiveawayOption != null ? selectedGiveawayOption.yearly_boosts : getSelectedSliderValue() * BoostRepository.giveawayBoostsPerPremium());
    }

    private long getSelectedPerUserStars() {
        final List<Long> values = getPerUserStarsValues();
        if (selectedStarsSliderIndex < 0 || selectedStarsSliderIndex >= values.size())
            selectedStarsSliderIndex = 0;
        if (selectedStarsSliderIndex >= values.size())
            return 1;
        return values.get(selectedStarsSliderIndex);
    }

    private long getSelectedPerUserStars(long stars) {
        final List<Long> values = getPerUserStarsValues(stars);
        if (values.isEmpty())
            return Math.round((float) stars / getSelectedPerUserStars());
        return values.get(Utilities.clamp(selectedStarsSliderIndex, values.size() - 1, 0));
    }

    public TL_stars.TL_starsGiveawayOption getSelectedStarsOption() {
        return getSelectedStarsOption(selectedStars);
    }

    public TL_stars.TL_starsGiveawayOption getSelectedStarsOption(long stars) {
        final ArrayList<TL_stars.TL_starsGiveawayOption> options = StarsController.getInstance(currentAccount).getGiveawayOptions();
        if (options != null) {
            for (int i = 0; i < options.size(); ++i) {
                final TL_stars.TL_starsGiveawayOption option = options.get(i);
                if (option != null && option.stars == stars) {
                    return option;
                }
            }
        }
        return null;
    }

    private List<Integer> getSliderValues() {
        final ArrayList<Integer> possibleCounts = new ArrayList<>();
        TL_stars.TL_starsGiveawayOption option = getSelectedStarsOption();
        if (option != null) {
            for (int i = 0; i < option.winners.size(); ++i) {
                final TL_stars.TL_starsGiveawayWinnersOption winnersOption = option.winners.get(i);
                if (option != null && !possibleCounts.contains(winnersOption.users)) {
                    possibleCounts.add(winnersOption.users);
                }
            }
        }
        return possibleCounts;
    }

    private List<Long> getPerUserStarsValues() {
        return getPerUserStarsValues(selectedStars);
    }
    private List<Long> getPerUserStarsValues(long selectedStars) {
        final ArrayList<Integer> possibleCounts = new ArrayList<>();
        final ArrayList<Long> stars = new ArrayList<>();
        TL_stars.TL_starsGiveawayOption option = getSelectedStarsOption(selectedStars);
        if (option != null) {
            for (int i = 0; i < option.winners.size(); ++i) {
                final TL_stars.TL_starsGiveawayWinnersOption winnersOption = option.winners.get(i);
                if (option != null && !possibleCounts.contains(winnersOption.users)) {
                    possibleCounts.add(winnersOption.users);
                    stars.add(winnersOption.per_user_stars);
                }
            }
        }
        return stars;
    }

    private List<Long> getStarsOptions() {
        final ArrayList<TL_stars.TL_starsGiveawayOption> options = StarsController.getInstance(currentAccount).getGiveawayOptions();
        final ArrayList<Long> possibleStars = new ArrayList<>();
        if (options != null) {
            for (int i = 0; i < options.size(); ++i) {
                final TL_stars.TL_starsGiveawayOption option = options.get(i);
                if (option != null && !possibleStars.contains(option.stars)) {
                    possibleStars.add(option.stars);
                }
            }
        }
        return possibleStars;
    }

    private boolean isPreparedGiveaway() {
        return prepaidGiveaway != null;
    }

    @SuppressLint("NotifyDataSetChanged")
    private void updateRows(boolean animated, boolean notify) {
        ArrayList<Item> oldItems = new ArrayList<>(items);
        items.clear();
        items.add(Item.asHeader(true));
        if (isPreparedGiveaway()) {
            items.add(Item.asSingleBoost(prepaidGiveaway));
        } else {
            items.add(Item.asBoost(BoostTypeCell.TYPE_STARS, 0, null, BoostTypeCell.TYPE_STARS));
        }
        items.add(Item.asDivider());
        boolean isChannel = ChatObject.isChannelAndNotMegaGroup(currentChat);
        if (!isPreparedGiveaway()) {
            BoostAdapter.Item header = Item.asSubTitleWithCounter(getString(R.string.BoostingStarsOptions), getSelectedSliderValueWithBoosts());
            items.add(header);
            final List<Long> starOptions = getStarsOptions();
            int optionsCount = 0;
            for (int i = 0; i < starOptions.size(); ++i) {
                final long stars = starOptions.get(i);
                TL_stars.TL_starsGiveawayOption option = getSelectedStarsOption(stars);
                if (option.missingStorePrice) continue;
                if (selectedStars == 0 && option.isDefault) {
                    selectedStars = option.stars;
                }
                if (option.extended && !starOptionsExpanded) continue;
                optionsCount++;
                items.add(Item.asOption(option, (starOptionsExpanded ? i : 2 + i), getSelectedPerUserStars(option.stars), selectedStars == option.stars, true));
            }
            if (!starOptionsExpanded && optionsCount < starOptions.size()) {
                items.add(Item.asExpandOptions());
            }
            if (optionsCount <= 0) {
                items.add(Item.asOption(null, 0, 1, false, true));
                items.add(Item.asOption(null, 1, 1, false, true));
                items.add(Item.asOption(null, 2, 1, false, false));
            }
            header.intValue = getSelectedSliderValueWithBoosts();
            items.add(Item.asDivider(getString(R.string.BoostingStarsOptionsInfo), false));

            final List<Integer> values = getSliderValues();
            if (selectedStarsSliderIndex < 0 || selectedStarsSliderIndex >= values.size()) selectedStarsSliderIndex = 0;
            if (values.size() > 1) {
                items.add(Item.asSubTitle(getString(R.string.BoostingStarsQuantityPrizes)));
                items.add(Item.asSlider(getSliderValues(), selectedStarsSliderIndex));
                items.add(Item.asDivider(getString(R.string.BoostingStarsQuantityPrizesInfo), false));
            }
        } else {
            selectedStars = prepaidGiveaway.stars;
        }

        items.add(Item.asSubTitle(getString(R.string.BoostingChannelsGroupsIncludedGiveaway)));
        items.add(Item.asChat(currentChat, false, isPreparedGiveaway() ? prepaidGiveaway.quantity : getSelectedSliderValueWithBoosts()));
        for (TLObject selectedChat : selectedChats) {
            if (selectedChat instanceof TLRPC.Chat) {
                items.add(Item.asChat((TLRPC.Chat) selectedChat, true, getSelectedSliderValueWithBoosts()));
            }
            if (selectedChat instanceof TLRPC.InputPeer) {
                items.add(Item.asPeer((TLRPC.InputPeer) selectedChat, true, getSelectedSliderValueWithBoosts()));
            }
        }
        if (selectedChats.size() < BoostRepository.giveawayAddPeersMax()) {
            items.add(Item.asAddChannel());
        }
        items.add(Item.asDivider(getString(R.string.BoostingChooseChannelsGroupsNeedToJoin), false));
        items.add(Item.asSubTitle(getString(R.string.BoostingEligibleUsers)));
        items.add(Item.asParticipants(ParticipantsTypeCell.TYPE_ALL, selectedParticipantsType, true, selectedCountries));
        items.add(Item.asParticipants(ParticipantsTypeCell.TYPE_NEW, selectedParticipantsType, false, selectedCountries));
        items.add(Item.asDivider(getString(isChannel ? R.string.BoostingChooseLimitGiveaway : R.string.BoostingChooseLimitGiveawayGroups), false));

        items.add(Item.asSwitcher(getString(R.string.BoostingGiveawayAdditionalPrizes), isAdditionalPrizeSelected, isAdditionalPrizeSelected, SwitcherCell.TYPE_ADDITION_PRIZE));

        if (isAdditionalPrizeSelected) {
            int quantity = isPreparedGiveaway() ? prepaidGiveaway.quantity : getSelectedSliderValue();
            items.add(Item.asEnterPrize(quantity));
            if (additionalPrize.isEmpty()) {
                items.add(Item.asDivider(AndroidUtilities.replaceTags(LocaleController.formatPluralString("BoostingStarsGiveawayAdditionPrizeCountHint", (int) selectedStars)), false));
            } else {
                items.add(Item.asDivider(AndroidUtilities.replaceTags(LocaleController.formatPluralString("BoostingStarsGiveawayAdditionPrizeCountNameHint", (int) selectedStars, quantity, additionalPrize)), false));
            }
        } else {
            items.add(Item.asDivider(getString(R.string.BoostingStarsGiveawayAdditionPrizeHint), false));
        }

        items.add(Item.asSubTitle(getString(R.string.BoostingDateWhenGiveawayEnds)));
        items.add(Item.asDateEnd(selectedEndDate));
        int quantity = isPreparedGiveaway() ? prepaidGiveaway.quantity : getSelectedSliderValue();
        items.add(Item.asDivider(LocaleController.formatPluralString(isChannel ? "BoostingStarsChooseRandom" : "BoostingStarsChooseRandomGroup", quantity, LocaleController.formatPluralString("BoostingStarsChooseRandomStars", (int) selectedStars)), false));

        items.add(Item.asSwitcher(getString(R.string.BoostingGiveawayShowWinners), isShowWinnersSelected, false, SwitcherCell.TYPE_WINNERS));
        items.add(Item.asDivider(getString(R.string.BoostingGiveawayShowWinnersHint), isPreparedGiveaway()));

        if (adapter == null) {
            return;
        }
        if (!notify) {
            return;
        }
        if (animated) {
            adapter.setItems(oldItems, items);
        } else {
            adapter.notifyDataSetChanged();
        }
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.BoostingStartGiveaway);
    }

    @Override
    protected RecyclerListView.SelectionAdapter createAdapter(RecyclerListView listView) {
        return adapter = new BoostAdapter(resourcesProvider);
    }

    public void onChatsSelected(List<TLRPC.Chat> chats, boolean animated) {
        selectedChats.clear();
        selectedChats.addAll(chats);
        updateRows(animated, true);
    }

    public void onCountrySelected(List<TLRPC.TL_help_country> countries) {
        selectedCountries.clear();
        selectedCountries.addAll(countries);
        updateRows(false, true);
    }
}
